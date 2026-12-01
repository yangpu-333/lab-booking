:On Error exit
USE master;
SET NOCOUNT ON;
IF DB_ID(N'LabBookingCourse') IS NULL
BEGIN
    EXEC(N'CREATE DATABASE LabBookingCourse');
    EXEC LabBookingCourse.sys.sp_addextendedproperty
       @name=N'CourseApplication', @value=N'LabBookingCourse-v1';
END
ELSE IF NOT EXISTS (SELECT 1 FROM LabBookingCourse.sys.extended_properties
                    WHERE class = 0 AND name=N'CourseApplication'
                    AND CONVERT(nvarchar(100), value)=N'LabBookingCourse-v1')
    THROW 50100, N'同名数据库属于其他项目，安装已停止。', 1;
GO
USE LabBookingCourse;
GO
:r schema.sql
:r workflow.sql
:r seed.sql
:r roles.sql
