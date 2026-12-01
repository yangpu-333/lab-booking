"""Exercise business procedures against the local SQL Server with independent sqlcmd sessions."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import subprocess
import threading
import uuid

parser = argparse.ArgumentParser()
parser.add_argument("--server", default="tcp:127.0.0.1,1433")
args = parser.parse_args()
log = []


def sql(body, principal="lab_web", error=None):
    # All SQL inputs come from this fixture, database-generated integer IDs or a UUID.
    prefix = "SET NOCOUNT ON; SET QUOTED_IDENTIFIER ON; " + (f"EXECUTE AS USER='{principal}'; " if principal else "")
    cmd = ["sqlcmd", "-S", args.server, "-E", "-C", "-d", "LabBookingCourse",
           "-f", "65001", "-W", "-h", "-1", "-b", "-r", "1", "-Q", prefix + body]
    result = subprocess.run(cmd, capture_output=True, encoding="utf-8", errors="replace", timeout=30)
    msg = (result.stdout + result.stderr).strip()
    if error is not None:
        if result.returncode == 0 or str(error) not in msg:
            raise AssertionError(f"Expected SQL error {error}. Received: {msg}")
        return error
    if result.returncode:
        raise RuntimeError(msg)
    return result.stdout.strip()


def integer(query, principal="lab_web"):
    return int(sql(query, principal))


def passed(name):
    log.append(name)
    print("PASS", name, flush=True)


def expect(expected, actual, label):
    if expected != actual:
        raise AssertionError(f"{label}: expected {expected}, got {actual}")
    passed(label)


def reject(query, code, label, principal="lab_web"):
    sql(query, principal, error=code)
    passed(f"{label} [SQL {code}]")


def slot(instrument, days):
    return integer(f"""
        DECLARE @s datetime2(0)=DATEADD(hour,9,DATEADD(day,{days},CONVERT(datetime2(0),CONVERT(date,SYSDATETIME()))));
        INSERT dbo.OpenSlot(instrument_id,starts_at,ends_at) VALUES({instrument},@s,DATEADD(hour,1,@s));
        SELECT CONVERT(int,SCOPE_IDENTITY());
    """, None)


def test(instrument):
    def user(username):
        return integer(f"SELECT id FROM dbo.AppUser WHERE username='{username}'")

    student, other, manager = [user(u) for u in ("student", "student2", "manager")]
    s, future, past = [slot(instrument,n) for n in (30,31,-3)]
    apply = lambda actor, which: f"EXEC dbo.CreateBooking {actor},{which},N'验收申请'"
    review = lambda b: f"EXEC dbo.ReviewBooking {manager},{b},'APPROVED',N'验收审批'"
    first, second = [integer(apply(actor,s)) for actor in (student,other)]
    reject(apply(student,s),50108,"duplicate request blocked")
    reject(f"EXEC dbo.ReviewBooking {student},{first},'APPROVED',N''",50111,"student cannot approve")
    barrier = threading.Barrier(2)

    def race(b):
        barrier.wait(timeout=10)
        # SQL sessions initiate independent transactions concurrently.
        try:
            integer(review(b))
            return 0
        except RuntimeError as exc:
            if "50113" in str(exc):
                return 50113
            raise

    with ThreadPoolExecutor(max_workers=2) as pool:
        expect([0,50113], sorted(pool.map(race, (first,second))), "two concurrent approvals: one success, one conflict")
    expect(1,integer(f"SELECT COUNT(*) FROM dbo.Booking WHERE slot_id={s} AND status='APPROVED'"),"only one occupied slot")
    expect(1,integer(f"SELECT COUNT(*) FROM dbo.BookingReview WHERE booking_id IN ({first},{second})"),"losing transaction has no review row")
    expect(1,integer(f"SELECT COUNT(*) FROM dbo.AuditLog WHERE actor_id={manager} AND target IN ('booking/{first}','booking/{second}') AND detail LIKE '%APPROVED'"),"trigger records exactly one approval by reviewer")

    def repair(which, item):
        return f"""DECLARE @s datetime2(0),@e datetime2(0);
            SELECT @s=starts_at,@e=ends_at FROM dbo.OpenSlot WHERE id={which};
            EXEC dbo.CreateMaintenance {manager},{item},@s,@e,N'校准';"""

    reject(repair(s,instrument),50119,"approved reservation blocks maintenance")
    workorder=integer(repair(future,instrument))
    available=f"SELECT COUNT(*) FROM dbo.AvailableSlots({instrument},NULL) WHERE id={future}"
    expect(0,integer(available),"availability hides maintenance")
    reject(apply(other,future),50107,"maintenance blocks reservation")
    integer(f"EXEC dbo.CloseMaintenance {manager},{workorder}")
    expect(1,integer(available),"closing work order releases slot")
    reject(f"UPDATE dbo.OpenSlot SET ends_at=DATEADD(minute,1,ends_at) WHERE id={s}",50101,"referenced slot cannot move")
    reject(f"INSERT dbo.OpenSlot(instrument_id,starts_at,ends_at) SELECT instrument_id,DATEADD(minute,5,starts_at),ends_at FROM dbo.OpenSlot WHERE id={s}",50102,"overlapping open slots rejected")
    historical=integer(f"""INSERT dbo.Booking(slot_id,user_id,purpose,status) VALUES({past},{student},N'验收结单','APPROVED');
                            SELECT CONVERT(int,SCOPE_IDENTITY());""",None)
    integer(f"""DECLARE @s datetime2(0),@e datetime2(0);
        SELECT @s=starts_at,@e=ends_at FROM dbo.OpenSlot WHERE id={past};
        EXEC dbo.CompleteBooking {manager},{historical},@s,@e;""")
    expect(60,integer(f"SELECT DATEDIFF(minute,started_at,ended_at) FROM dbo.UsageRecord WHERE booking_id={historical}"),"completion persists actual minutes")
    expect(0,integer(f"SELECT COUNT(*) FROM dbo.vMyBookings WHERE user_id<>{student}","student"),"reader view hides other users")
    reject("SELECT COUNT(password_hash) FROM dbo.AppUser",229,"reader cannot inspect credential table","student")
    reject(review(first),229,"reader cannot execute approval","student")
    reject(apply(other,future),50104,"reader cannot apply as another user","student")
    outsider=integer(f"SELECT TOP(1) id FROM dbo.Instrument WHERE lab_id<>(SELECT lab_id FROM dbo.AppUser WHERE id={manager})")
    reject(repair(future,outsider),50111,"manager cannot operate another lab")
    reject(f"UPDATE dbo.Booking SET status='APPROVED' WHERE id={first}",229,"service cannot directly edit bookings")
    expect(1,integer("SELECT IIF(EXISTS(SELECT 1 FROM dbo.vSecurityAudit),1,0)","auditor"),"auditor may view event log")
    reject("UPDATE dbo.AuditLog SET detail=N'' WHERE 1=0",229,"auditor cannot edit event log","auditor")


def main():
    tag="VERIFY-"+uuid.uuid4().hex
    instrument=integer(f"""INSERT dbo.Instrument(model_id,lab_id,asset_code,name)
        SELECT model_id,lab_id,'{tag}',N'临时验收仪器' FROM dbo.Instrument WHERE asset_code='OPT-001';
        SELECT CONVERT(int,SCOPE_IDENTITY());""",None)
    try:
        test(instrument)
    finally:
        sql(f"""SET XACT_ABORT ON; BEGIN TRAN;
            DECLARE @i int=(SELECT id FROM dbo.Instrument WHERE id={instrument} AND asset_code='{tag}');
            DECLARE @b TABLE(id int PRIMARY KEY);
            INSERT @b SELECT b.id FROM dbo.Booking b JOIN dbo.OpenSlot s ON b.slot_id=s.id WHERE s.instrument_id=@i;
            DELETE a FROM dbo.AuditLog a WHERE EXISTS(SELECT 1 FROM @b b WHERE a.target=CONCAT('booking/',b.id))
              OR EXISTS(SELECT 1 FROM dbo.Maintenance m WHERE m.instrument_id=@i AND a.target=CONCAT('maintenance/',m.id));
            DELETE u FROM dbo.UsageRecord u JOIN @b b ON u.booking_id=b.id;
            DELETE r FROM dbo.BookingReview r JOIN @b b ON r.booking_id=b.id;
            DELETE b FROM dbo.Booking b JOIN @b x ON x.id=b.id;
            DELETE dbo.Maintenance WHERE instrument_id=@i;
            DELETE dbo.OpenSlot WHERE instrument_id=@i;
            DELETE dbo.Instrument WHERE id=@i;
            COMMIT;""",None)
    print(f"{len(log)} checks passed. Test instrument and test events removed.")


if __name__ == "__main__":
    main()
