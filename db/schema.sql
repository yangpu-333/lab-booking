SET XACT_ABORT ON;
SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
SET NOCOUNT ON;
IF OBJECT_ID('dbo.Campus','U') IS NULL
BEGIN
BEGIN TRANSACTION;
CREATE TABLE dbo.Campus (
    id int IDENTITY PRIMARY KEY,
    name nvarchar(80) NOT NULL UNIQUE
);
CREATE TABLE dbo.Lab (
    id int IDENTITY PRIMARY KEY,
    campus_id int NOT NULL REFERENCES dbo.Campus(id),
    name nvarchar(100) NOT NULL,
    UNIQUE(campus_id,name)
);
CREATE TABLE dbo.Category (
    id int IDENTITY PRIMARY KEY,
    name nvarchar(80) NOT NULL UNIQUE
);
CREATE TABLE dbo.InstrumentModel (
    id int IDENTITY PRIMARY KEY,
    category_id int NOT NULL REFERENCES dbo.Category(id),
    brand nvarchar(100) NOT NULL,
    model_name nvarchar(160) NOT NULL,
    UNIQUE(brand,model_name)
);
CREATE TABLE dbo.Instrument (
    id int IDENTITY PRIMARY KEY,
    model_id int NOT NULL REFERENCES dbo.InstrumentModel(id),
    lab_id int NOT NULL REFERENCES dbo.Lab(id),
    asset_code nvarchar(80) NOT NULL UNIQUE,
    name nvarchar(160) NOT NULL,
    description nvarchar(1000) NOT NULL DEFAULT N''
);
CREATE TABLE dbo.AppUser (
    id int IDENTITY PRIMARY KEY,
    username nvarchar(64) NOT NULL UNIQUE,
    password_hash varchar(300) NOT NULL,
    display_name nvarchar(80) NOT NULL,
    lab_id int NULL REFERENCES dbo.Lab(id),
    status varchar(10) NOT NULL DEFAULT 'PENDING'
        CHECK(status IN ('PENDING','ACTIVE','REJECTED'))
);
CREATE TABLE dbo.AppRole (
    id int IDENTITY PRIMARY KEY,
    code varchar(16) NOT NULL UNIQUE CHECK(code IN ('USER','MANAGER','ADMIN','AUDITOR'))
);
CREATE TABLE dbo.UserRole (
    user_id int NOT NULL REFERENCES dbo.AppUser(id),
    role_id int NOT NULL REFERENCES dbo.AppRole(id),
    PRIMARY KEY(user_id,role_id)
);
CREATE TABLE dbo.OpenSlot (
    id int IDENTITY PRIMARY KEY,
    instrument_id int NOT NULL REFERENCES dbo.Instrument(id),
    starts_at datetime2(0) NOT NULL,
    ends_at datetime2(0) NOT NULL,
    CHECK(starts_at < ends_at),
    UNIQUE(instrument_id,starts_at)
);
CREATE TABLE dbo.Booking (
    id int IDENTITY PRIMARY KEY,
    slot_id int NOT NULL REFERENCES dbo.OpenSlot(id),
    user_id int NOT NULL REFERENCES dbo.AppUser(id),
    purpose nvarchar(300) NOT NULL CHECK(LEN(LTRIM(RTRIM(purpose)))>0),
    status varchar(12) NOT NULL DEFAULT 'PENDING'
        CHECK(status IN ('PENDING','APPROVED','REJECTED','COMPLETED','CANCELLED')),
    created_at datetime2(0) NOT NULL DEFAULT SYSDATETIME()
);
CREATE UNIQUE INDEX UX_Booking_Occupied ON dbo.Booking(slot_id)
WHERE status IN ('APPROVED','COMPLETED');
CREATE UNIQUE INDEX UX_Booking_ActiveRequest ON dbo.Booking(slot_id,user_id)
WHERE status IN ('PENDING','APPROVED','COMPLETED');
CREATE INDEX IX_Booking_User ON dbo.Booking(user_id,created_at DESC) INCLUDE(status,slot_id);
CREATE TABLE dbo.BookingReview (
    id int IDENTITY PRIMARY KEY,
    booking_id int NOT NULL UNIQUE REFERENCES dbo.Booking(id),
    reviewer_id int NOT NULL REFERENCES dbo.AppUser(id),
    decision varchar(10) NOT NULL CHECK(decision IN ('APPROVED','REJECTED')),
    note nvarchar(300) NOT NULL DEFAULT N'',
    reviewed_at datetime2(0) NOT NULL DEFAULT SYSDATETIME()
);
CREATE TABLE dbo.UsageRecord (
    id int IDENTITY PRIMARY KEY,
    booking_id int NOT NULL UNIQUE REFERENCES dbo.Booking(id),
    started_at datetime2(0) NOT NULL,
    ended_at datetime2(0) NOT NULL,
    CHECK(started_at < ended_at)
);
CREATE TABLE dbo.Maintenance (
    id int IDENTITY PRIMARY KEY,
    instrument_id int NOT NULL REFERENCES dbo.Instrument(id),
    assignee_id int NOT NULL REFERENCES dbo.AppUser(id),
    starts_at datetime2(0) NOT NULL,
    ends_at datetime2(0) NOT NULL,
    reason nvarchar(300) NOT NULL CHECK(LEN(LTRIM(RTRIM(reason)))>0),
    status varchar(10) NOT NULL DEFAULT 'OPEN' CHECK(status IN ('OPEN','CLOSED')),
    CHECK(starts_at < ends_at)
);
CREATE INDEX IX_Maintenance_Interval ON dbo.Maintenance(instrument_id,starts_at)
INCLUDE(ends_at,status);
CREATE TABLE dbo.CatalogCandidate (
    id int IDENTITY PRIMARY KEY,
    source_url nvarchar(600) NOT NULL,
    source_key varchar(128) NOT NULL UNIQUE,
    name nvarchar(160) NOT NULL,
    brand nvarchar(100) NOT NULL,
    model_name nvarchar(160) NOT NULL,
    status varchar(10) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','APPROVED','REJECTED')),
    reviewer_id int NULL REFERENCES dbo.AppUser(id),
    reviewed_at datetime2(0) NULL,
    published_instrument_id int NULL REFERENCES dbo.Instrument(id),
    CHECK((status='PENDING' AND reviewer_id IS NULL AND reviewed_at IS NULL AND published_instrument_id IS NULL)
       OR (status='REJECTED' AND reviewer_id IS NOT NULL AND reviewed_at IS NOT NULL AND published_instrument_id IS NULL)
       OR (status='APPROVED' AND reviewer_id IS NOT NULL AND reviewed_at IS NOT NULL AND published_instrument_id IS NOT NULL))
);
CREATE TABLE dbo.AuditLog (
    id int IDENTITY PRIMARY KEY,
    actor_id int NULL REFERENCES dbo.AppUser(id),
    action nvarchar(60) NOT NULL,
    target nvarchar(160) NOT NULL,
    detail nvarchar(1000) NOT NULL DEFAULT N'',
    occurred_at datetime2(0) NOT NULL DEFAULT SYSDATETIME()
);
CREATE INDEX IX_AuditLog_ActorTime ON dbo.AuditLog(actor_id,occurred_at DESC) INCLUDE(action);
CREATE INDEX IX_AuditLog_Time ON dbo.AuditLog(occurred_at DESC) INCLUDE(action,actor_id);
COMMIT TRANSACTION;
END;
GO
