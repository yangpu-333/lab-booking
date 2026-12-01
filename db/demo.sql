:On Error exit
USE LabBookingCourse;
GO
SET NOCOUNT ON;
SET QUOTED_IDENTIFIER ON;
SET XACT_ABORT ON;
-- Explicitly prepare a historical demo for the actual-usage form.
-- Reuse an existing approved historical demo before creating another one.
DECLARE @i int=(SELECT id FROM dbo.Instrument WHERE asset_code=N'OPT-001'),
        @student int=(SELECT id FROM dbo.AppUser WHERE username='student'),
        @manager int=(SELECT id FROM dbo.AppUser WHERE username='manager'),
        @slot int,@booking int,@start datetime2(0),@finish datetime2(0);
IF @i IS NULL OR @student IS NULL OR @manager IS NULL THROW 50130,N'请先安装演示数据。',1;
BEGIN TRAN;
EXEC dbo.LockInstrument @i;
SELECT TOP(1) @booking=b.id FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id
WHERE s.instrument_id=@i AND b.status='APPROVED' AND s.ends_at<=SYSDATETIME()
  AND b.purpose IN (N'历史样品测量（演示数据）',N'历史结单演示') ORDER BY s.ends_at DESC;
IF @booking IS NULL
BEGIN
    WITH d AS (SELECT 1 n UNION ALL SELECT n+1 FROM d WHERE n<365),
    candidates AS (SELECT DATEADD(hour,7,DATEADD(day,-n,CONVERT(datetime2(0),CONVERT(date,SYSDATETIME())))) starts_at FROM d)
    SELECT TOP(1) @start=starts_at FROM candidates t
    WHERE NOT EXISTS(SELECT 1 FROM dbo.OpenSlot s WHERE s.instrument_id=@i AND s.starts_at<DATEADD(hour,1,t.starts_at) AND s.ends_at>t.starts_at)
      AND NOT EXISTS(SELECT 1 FROM dbo.Maintenance m WHERE m.instrument_id=@i AND m.starts_at<DATEADD(hour,1,t.starts_at) AND m.ends_at>t.starts_at)
    ORDER BY starts_at DESC OPTION(MAXRECURSION 366);
    IF @start IS NULL THROW 50131,N'过去一年内未找到空闲的演示时段。',1;
    SET @finish=DATEADD(hour,1,@start);
    INSERT dbo.OpenSlot(instrument_id,starts_at,ends_at) VALUES(@i,@start,@finish);
    SET @slot=CONVERT(int,SCOPE_IDENTITY());
    EXEC sys.sp_set_session_context @key=N'actor_id',@value=@manager;
    INSERT dbo.Booking(slot_id,user_id,purpose,status,created_at) VALUES(@slot,@student,N'历史结单演示','APPROVED',DATEADD(day,-1,@start));
    SET @booking=CONVERT(int,SCOPE_IDENTITY());
    INSERT dbo.BookingReview(booking_id,reviewer_id,decision,note,reviewed_at)
    VALUES(@booking,@manager,'APPROVED',N'现场结单样本',DATEADD(hour,-1,@start));
END;
COMMIT;
SELECT b.id AS booking_id,i.asset_code,i.name,s.starts_at,s.ends_at,b.status
FROM dbo.Booking b JOIN dbo.OpenSlot s ON b.slot_id=s.id JOIN dbo.Instrument i ON i.id=s.instrument_id WHERE b.id=@booking;
