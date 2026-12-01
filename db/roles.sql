IF DATABASE_PRINCIPAL_ID('lab_reader') IS NULL CREATE ROLE lab_reader;
IF DATABASE_PRINCIPAL_ID('lab_manager') IS NULL CREATE ROLE lab_manager;
IF DATABASE_PRINCIPAL_ID('lab_admin') IS NULL CREATE ROLE lab_admin;
IF DATABASE_PRINCIPAL_ID('lab_auditor') IS NULL CREATE ROLE lab_auditor;
IF DATABASE_PRINCIPAL_ID('lab_service') IS NULL CREATE ROLE lab_service;
GO
CREATE OR ALTER VIEW dbo.vInstrumentCatalog AS
SELECT i.id,i.asset_code,i.name,i.description,i.lab_id,l.name AS lab_name,c.id AS campus_id,
       c.name AS campus_name,i.model_id,m.brand,m.model_name,k.id AS category_id,k.name AS category_name
FROM dbo.Instrument i JOIN dbo.InstrumentModel m ON m.id=i.model_id
JOIN dbo.Category k ON k.id=m.category_id JOIN dbo.Lab l ON l.id=i.lab_id JOIN dbo.Campus c ON c.id=l.campus_id;
GO
CREATE OR ALTER FUNCTION dbo.CurrentActor() RETURNS int AS
BEGIN
    IF USER_NAME()='dbo' OR IS_MEMBER('lab_service')=1 RETURN TRY_CONVERT(int,SESSION_CONTEXT(N'actor_id'));
    RETURN (SELECT id FROM dbo.AppUser WHERE username=USER_NAME() AND status='ACTIVE');
END;
GO
CREATE OR ALTER VIEW dbo.vMyBookings AS
SELECT b.id,b.user_id,b.slot_id,b.purpose,b.status,b.created_at,s.instrument_id,s.starts_at,s.ends_at,i.name AS instrument_name
FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id JOIN dbo.Instrument i ON i.id=s.instrument_id
WHERE b.user_id=dbo.CurrentActor();
GO
CREATE OR ALTER VIEW dbo.vLabQueue AS
SELECT b.id,b.user_id,b.slot_id,b.purpose,b.status,b.created_at,s.instrument_id,s.starts_at,s.ends_at,
       i.lab_id,i.name AS instrument_name,u.display_name
FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id JOIN dbo.Instrument i ON i.id=s.instrument_id
JOIN dbo.AppUser u ON u.id=b.user_id
WHERE dbo.CanManage(dbo.CurrentActor(),i.id)=1;
GO
CREATE OR ALTER VIEW dbo.vSecurityAudit AS
SELECT a.id,a.actor_id,u.username,a.action,a.target,a.detail,a.occurred_at
FROM dbo.AuditLog a LEFT JOIN dbo.AppUser u ON u.id=a.actor_id;
GO
IF DATABASE_PRINCIPAL_ID('student') IS NULL CREATE USER student WITHOUT LOGIN;
IF DATABASE_PRINCIPAL_ID('student2') IS NULL CREATE USER student2 WITHOUT LOGIN;
IF DATABASE_PRINCIPAL_ID('manager') IS NULL CREATE USER manager WITHOUT LOGIN;
IF DATABASE_PRINCIPAL_ID('admin') IS NULL CREATE USER [admin] WITHOUT LOGIN;
IF DATABASE_PRINCIPAL_ID('auditor') IS NULL CREATE USER auditor WITHOUT LOGIN;
IF DATABASE_PRINCIPAL_ID('lab_web') IS NULL CREATE USER lab_web WITHOUT LOGIN;
GO
IF IS_ROLEMEMBER('lab_reader','student')<>1 ALTER ROLE lab_reader ADD MEMBER student;
IF IS_ROLEMEMBER('lab_reader','student2')<>1 ALTER ROLE lab_reader ADD MEMBER student2;
IF IS_ROLEMEMBER('lab_manager','manager')<>1 ALTER ROLE lab_manager ADD MEMBER manager;
IF IS_ROLEMEMBER('lab_admin','admin')<>1 ALTER ROLE lab_admin ADD MEMBER [admin];
IF IS_ROLEMEMBER('lab_auditor','auditor')<>1 ALTER ROLE lab_auditor ADD MEMBER auditor;
IF IS_ROLEMEMBER('lab_service','lab_web')<>1 ALTER ROLE lab_service ADD MEMBER lab_web;
GRANT SELECT ON dbo.vInstrumentCatalog TO lab_reader,lab_manager,lab_admin,lab_service;
GRANT SELECT ON dbo.AvailableSlots TO lab_reader,lab_manager,lab_admin,lab_service;
GRANT SELECT ON dbo.vMyBookings TO lab_reader,lab_service;
GRANT SELECT ON dbo.vLabQueue TO lab_manager,lab_admin,lab_service;
GRANT SELECT ON dbo.vSecurityAudit TO lab_auditor,lab_admin,lab_service;
GRANT EXECUTE ON dbo.CreateBooking TO lab_reader,lab_service;
GRANT EXECUTE ON dbo.CancelBooking TO lab_reader,lab_manager,lab_admin,lab_service;
GRANT EXECUTE ON dbo.ReviewBooking TO lab_manager,lab_admin,lab_service;
GRANT EXECUTE ON dbo.CompleteBooking TO lab_manager,lab_admin,lab_service;
GRANT EXECUTE ON dbo.CreateMaintenance TO lab_manager,lab_admin,lab_service;
GRANT EXECUTE ON dbo.CloseMaintenance TO lab_manager,lab_admin,lab_service;
GRANT EXECUTE ON dbo.LockInstrument TO lab_service;
-- The local HTTP service authenticates end users and performs its own scope checks.
-- Only the business procedures can change bookings, reviews, usage and work orders.
GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.Campus TO lab_service;
GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.Lab TO lab_service;
GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.Category TO lab_service;
GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.InstrumentModel TO lab_service;
GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.Instrument TO lab_service;
GRANT SELECT, INSERT, UPDATE, DELETE ON dbo.OpenSlot TO lab_service;
GRANT SELECT, INSERT, UPDATE ON dbo.AppUser TO lab_service;
GRANT SELECT ON dbo.AppRole TO lab_service;
GRANT SELECT, INSERT, DELETE ON dbo.UserRole TO lab_service;
GRANT SELECT, INSERT, UPDATE ON dbo.CatalogCandidate TO lab_service;
GRANT SELECT, INSERT ON dbo.AuditLog TO lab_service;
GRANT SELECT ON dbo.Booking TO lab_service;
GRANT SELECT ON dbo.BookingReview TO lab_service;
GRANT SELECT ON dbo.UsageRecord TO lab_service;
GRANT SELECT ON dbo.Maintenance TO lab_service;
GO
PRINT N'LabBookingCourse 就绪。';
