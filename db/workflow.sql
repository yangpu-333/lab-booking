CREATE OR ALTER FUNCTION dbo.HasRole(@actor int, @role varchar(16))
RETURNS bit
AS
BEGIN
    RETURN CASE WHEN EXISTS (
        SELECT 1 FROM dbo.AppUser u JOIN dbo.UserRole ur ON ur.user_id=u.id
        JOIN dbo.AppRole r ON r.id=ur.role_id
        WHERE u.id=@actor AND u.status='ACTIVE' AND r.code=@role
          AND (USER_NAME()='dbo' OR USER_NAME()=u.username OR IS_MEMBER('lab_service')=1)
    ) THEN 1 ELSE 0 END;
END;
GO
CREATE OR ALTER FUNCTION dbo.CanManage(@actor int,@instrument int)
RETURNS bit
AS
BEGIN
    RETURN CASE WHEN dbo.HasRole(@actor,'ADMIN')=1 OR
        (dbo.HasRole(@actor,'MANAGER')=1 AND EXISTS (
            SELECT 1 FROM dbo.Instrument i JOIN dbo.AppUser u ON u.lab_id=i.lab_id
            WHERE i.id=@instrument AND u.id=@actor)) THEN 1 ELSE 0 END;
END;
GO
CREATE OR ALTER FUNCTION dbo.AvailableSlots(@instrument_id int,@day date)
RETURNS TABLE AS RETURN (
    SELECT s.id,s.instrument_id,s.starts_at,s.ends_at FROM dbo.OpenSlot s
    WHERE s.instrument_id=@instrument_id AND s.starts_at>SYSDATETIME()
      AND (@day IS NULL OR CAST(s.starts_at AS date)=@day)
      AND NOT EXISTS (SELECT 1 FROM dbo.Booking b WHERE b.slot_id=s.id AND b.status IN ('APPROVED','COMPLETED'))
      AND NOT EXISTS (SELECT 1 FROM dbo.Maintenance m WHERE m.instrument_id=s.instrument_id
             AND m.status='OPEN' AND m.starts_at<s.ends_at AND m.ends_at>s.starts_at)
);
GO
CREATE OR ALTER TRIGGER dbo.tr_BookingAudit ON dbo.Booking
AFTER INSERT, UPDATE AS
BEGIN
    SET NOCOUNT ON;
    INSERT dbo.AuditLog(actor_id,action,target,detail)
    SELECT COALESCE(TRY_CONVERT(int,SESSION_CONTEXT(N'actor_id')),i.user_id),
        N'BOOKING_STATUS', CONCAT(N'booking/',i.id),
        CONCAT(COALESCE(d.status,'NEW'),N' → ',i.status)
    FROM inserted i LEFT JOIN deleted d ON d.id=i.id
    WHERE d.id IS NULL OR d.status<>i.status;
END;
GO
CREATE OR ALTER TRIGGER dbo.tr_OpenSlotIntegrity ON dbo.OpenSlot
AFTER INSERT, UPDATE AS
BEGIN
    SET NOCOUNT ON;
    IF EXISTS (
      SELECT 1 FROM inserted i JOIN deleted d ON d.id=i.id
      WHERE (i.instrument_id<>d.instrument_id OR i.starts_at<>d.starts_at OR i.ends_at<>d.ends_at)
        AND EXISTS(SELECT 1 FROM dbo.Booking b WHERE b.slot_id=i.id))
        THROW 50101,N'已有预约的时段不可移动。',1;
    IF EXISTS (
      SELECT 1 FROM inserted i JOIN dbo.OpenSlot s WITH (UPDLOCK,HOLDLOCK)
      ON i.instrument_id=s.instrument_id AND s.id<>i.id AND s.starts_at<i.ends_at AND s.ends_at>i.starts_at)
        THROW 50102,N'同一仪器的开放时段不可重叠。',1;
END;
GO
CREATE OR ALTER PROCEDURE dbo.LockInstrument @instrument_id int
AS
BEGIN
    SET NOCOUNT ON;
    DECLARE @resource nvarchar(255)=CONCAT(N'LabBooking/instrument/',@instrument_id), @rc int;
    EXEC @rc=sys.sp_getapplock @Resource=@resource,@LockMode='Exclusive',@LockOwner='Transaction',@LockTimeout=8000;
    IF @rc<0 THROW 50103,N'仪器排期正在变更，请重试。',1;
END;
GO
CREATE OR ALTER PROCEDURE dbo.CreateBooking @actor_id int,@slot_id int,@purpose nvarchar(300)
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;
    IF dbo.HasRole(@actor_id,'USER')=0 THROW 50104,N'无预约权限。',1;
    IF NULLIF(TRIM(@purpose),N'') IS NULL THROW 50105,N'请填写使用目的。',1;
    DECLARE @instrument int=(SELECT instrument_id FROM dbo.OpenSlot WHERE id=@slot_id);
    IF @instrument IS NULL THROW 50106,N'时段不存在。',1;
    BEGIN TRANSACTION;
    EXEC dbo.LockInstrument @instrument;
    IF NOT EXISTS(SELECT 1 FROM dbo.AvailableSlots(@instrument,NULL) WHERE id=@slot_id)
        THROW 50107,N'该时段已被占用、维修中或已开始。',1;
    IF EXISTS(SELECT 1 FROM dbo.Booking WHERE slot_id=@slot_id AND user_id=@actor_id
              AND status IN ('PENDING','APPROVED','COMPLETED'))
        THROW 50108,N'已提交过该时段的申请。',1;
    EXEC sys.sp_set_session_context @key=N'actor_id',@value=@actor_id;
    INSERT dbo.Booking(slot_id,user_id,purpose) VALUES(@slot_id,@actor_id,TRIM(@purpose));
    DECLARE @id int=CONVERT(int,SCOPE_IDENTITY());
    COMMIT;
    SELECT @id AS id;
END;
GO
CREATE OR ALTER PROCEDURE dbo.ReviewBooking @actor_id int,@booking_id int,@decision varchar(10),@note nvarchar(300)=N''
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;
    IF @decision IS NULL OR @decision NOT IN ('APPROVED','REJECTED') THROW 50109,N'审核结果无效。',1;
    DECLARE @instrument int,@slot int;
    SELECT @instrument=s.instrument_id,@slot=s.id FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id WHERE b.id=@booking_id;
    IF @slot IS NULL THROW 50110,N'预约不存在。',1;
    IF dbo.CanManage(@actor_id,@instrument)=0 THROW 50111,N'无权管理该实验室。',1;
    BEGIN TRANSACTION;
    EXEC dbo.LockInstrument @instrument;
    IF NOT EXISTS(SELECT 1 FROM dbo.Booking WHERE id=@booking_id AND status='PENDING')
        THROW 50112,N'只有待审预约可以审核。',1;
    IF @decision='APPROVED' AND NOT EXISTS(SELECT 1 FROM dbo.AvailableSlots(@instrument,NULL) WHERE id=@slot)
        THROW 50113,N'预约冲突：时段已占用、维修中或已开始。',1;
    EXEC sys.sp_set_session_context @key=N'actor_id',@value=@actor_id;
    UPDATE dbo.Booking SET status=@decision WHERE id=@booking_id;
    INSERT dbo.BookingReview(booking_id,reviewer_id,decision,note) VALUES(@booking_id,@actor_id,@decision,COALESCE(@note,N''));
    COMMIT;
    SELECT @booking_id AS id;
END;
GO
CREATE OR ALTER PROCEDURE dbo.CancelBooking @actor_id int,@booking_id int
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;
    DECLARE @instrument int,@owner int,@start datetime2(0);
    SELECT @instrument=s.instrument_id,@owner=b.user_id,@start=s.starts_at FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id WHERE b.id=@booking_id;
    IF @instrument IS NULL THROW 50110,N'预约不存在。',1;
    IF NOT ((dbo.HasRole(@actor_id,'USER')=1 AND @owner=@actor_id) OR dbo.CanManage(@actor_id,@instrument)=1)
        THROW 50114,N'无权取消该预约。',1;
    BEGIN TRANSACTION;
    EXEC dbo.LockInstrument @instrument;
    EXEC sys.sp_set_session_context @key=N'actor_id',@value=@actor_id;
    UPDATE dbo.Booking SET status='CANCELLED' WHERE id=@booking_id AND status IN ('PENDING','APPROVED') AND @start>SYSDATETIME();
    IF @@ROWCOUNT=0 THROW 50115,N'该预约已开始或不能取消。',1;
    COMMIT;
    SELECT @booking_id AS id;
END;
GO
CREATE OR ALTER PROCEDURE dbo.CompleteBooking @actor_id int,@booking_id int,@started_at datetime2(0),@ended_at datetime2(0)
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;
    DECLARE @instrument int,@start datetime2(0),@finish datetime2(0);
    SELECT @instrument=s.instrument_id,@start=s.starts_at,@finish=s.ends_at FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id WHERE b.id=@booking_id;
    IF @instrument IS NULL THROW 50110,N'预约不存在。',1;
    IF dbo.CanManage(@actor_id,@instrument)=0 THROW 50111,N'无权管理该实验室。',1;
    IF @started_at IS NULL OR @ended_at IS NULL OR @started_at<@start OR @ended_at>@finish OR @started_at>=@ended_at OR @ended_at>SYSDATETIME()
        THROW 50116,N'实际使用时间须位于预约时段内，结束时间不得晚于当前时间。',1;
    BEGIN TRANSACTION;
    EXEC dbo.LockInstrument @instrument;
    EXEC sys.sp_set_session_context @key=N'actor_id',@value=@actor_id;
    UPDATE dbo.Booking SET status='COMPLETED' WHERE id=@booking_id AND status='APPROVED';
    IF @@ROWCOUNT=0 THROW 50117,N'仅能登记已批准且尚未结单的预约。',1;
    INSERT dbo.UsageRecord(booking_id,started_at,ended_at) VALUES(@booking_id,@started_at,@ended_at);
    COMMIT;
    SELECT @booking_id AS id;
END;
GO
CREATE OR ALTER PROCEDURE dbo.CreateMaintenance @actor_id int,@instrument_id int,@starts_at datetime2(0),@ends_at datetime2(0),@reason nvarchar(300)
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;
    IF dbo.CanManage(@actor_id,@instrument_id)=0 THROW 50111,N'无权管理该实验室。',1;
    IF @starts_at IS NULL OR @ends_at IS NULL OR @starts_at>=@ends_at OR @ends_at<=SYSDATETIME()
        THROW 50118,N'维修须有有效时间段，结束时间须在将来。',1;
    BEGIN TRANSACTION;
    EXEC dbo.LockInstrument @instrument_id;
    IF EXISTS(SELECT 1 FROM dbo.Maintenance WHERE instrument_id=@instrument_id AND status='OPEN' AND starts_at<@ends_at AND ends_at>@starts_at)
       OR EXISTS(SELECT 1 FROM dbo.OpenSlot s JOIN dbo.Booking b ON b.slot_id=s.id WHERE s.instrument_id=@instrument_id
                 AND b.status IN ('APPROVED','COMPLETED') AND s.starts_at<@ends_at AND s.ends_at>@starts_at)
       THROW 50119,N'维修区间与有效预约或其他维修工单重叠。',1;
    INSERT dbo.Maintenance(instrument_id,assignee_id,starts_at,ends_at,reason) VALUES(@instrument_id,@actor_id,@starts_at,@ends_at,@reason);
    DECLARE @id int=CONVERT(int,SCOPE_IDENTITY());
    INSERT dbo.AuditLog(actor_id,action,target,detail) VALUES(@actor_id,N'MAINTENANCE_OPEN',CONCAT('maintenance/',@id),@reason);
    COMMIT;
    SELECT @id AS id;
END;
GO
CREATE OR ALTER PROCEDURE dbo.CloseMaintenance @actor_id int,@maintenance_id int
AS
BEGIN
    SET NOCOUNT ON;
    SET XACT_ABORT ON;
    DECLARE @instrument int=(SELECT instrument_id FROM dbo.Maintenance WHERE id=@maintenance_id);
    IF @instrument IS NULL THROW 50120,N'工单不存在。',1;
    IF dbo.CanManage(@actor_id,@instrument)=0 THROW 50111,N'无权管理该实验室。',1;
    BEGIN TRANSACTION;
    EXEC dbo.LockInstrument @instrument;
    UPDATE dbo.Maintenance SET status='CLOSED' WHERE id=@maintenance_id AND status='OPEN';
    IF @@ROWCOUNT=0 THROW 50121,N'该工单已经关闭。',1;
    INSERT dbo.AuditLog(actor_id,action,target,detail) VALUES(@actor_id,N'MAINTENANCE_CLOSE',CONCAT('maintenance/',@maintenance_id),N'关闭工单');
    COMMIT;
    SELECT @maintenance_id AS id;
END;
GO
