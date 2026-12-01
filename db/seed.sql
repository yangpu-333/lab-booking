SET NOCOUNT ON;
SET XACT_ABORT ON;
IF NOT EXISTS(SELECT 1 FROM sys.extended_properties WHERE class=0 AND name=N'LabBookingSeed_v1')
BEGIN
    BEGIN TRANSACTION;
    INSERT dbo.Campus(name) VALUES(N'学院路校区'),(N'沙河校区');
    INSERT dbo.Lab(campus_id,name)
    SELECT c.id,v.lab FROM (VALUES
       (N'学院路校区',N'光学表征实验室'),(N'学院路校区',N'精密测量实验室'),
       (N'沙河校区',N'材料分析实验室'),(N'沙河校区',N'电子测试实验室')) v(campus,lab)
    JOIN dbo.Campus c ON c.name=v.campus;
    INSERT dbo.Category(name) VALUES(N'光学成像'),(N'材料表征'),(N'电子测量');
    INSERT dbo.InstrumentModel(category_id,brand,model_name)
    SELECT c.id,v.brand,v.model FROM (VALUES
       (N'光学成像',N'示例光学',N'OPT-500'),(N'光学成像',N'示例光学',N'Confocal-2'),
       (N'材料表征',N'示例精仪',N'XRD-300'),(N'材料表征',N'示例精仪',N'Raman-2'),
       (N'电子测量',N'示例测控',N'Scope-400'),(N'电子测量',N'示例测控',N'Source-20')) v(category,brand,model)
    JOIN dbo.Category c ON c.name=v.category;
    INSERT dbo.Instrument(model_id,lab_id,asset_code,name,description)
    SELECT m.id,l.id,v.code,v.name,v.descr FROM (VALUES
      (N'光学表征实验室',N'OPT-500',N'OPT-001',N'研究级光学显微镜',N'用于薄片和表面形貌的明场观察。'),
      (N'光学表征实验室',N'Confocal-2',N'OPT-002',N'共聚焦显微镜',N'提供光学切片与三维成像。'),
      (N'光学表征实验室',N'Raman-2',N'OPT-003',N'显微拉曼光谱仪',N'对样品选区进行光谱分析。'),
      (N'精密测量实验室',N'OPT-500',N'MET-001',N'精密测量显微镜',N'用于尺寸和微结构测量。'),
      (N'精密测量实验室',N'Scope-400',N'MET-002',N'多通道数字示波器',N'实验信号采集与时域分析。'),
      (N'材料分析实验室',N'XRD-300',N'MAT-001',N'X 射线衍射仪',N'材料晶相与结构分析。'),
      (N'材料分析实验室',N'Raman-2',N'MAT-002',N'材料拉曼光谱仪',N'材料成分及晶格振动分析。'),
      (N'电子测试实验室',N'Source-20',N'ELE-001',N'精密源测量单元',N'电子元件的电流电压特性测试。')
    ) v(lab,model,code,name,descr)
    JOIN dbo.Lab l ON l.name=v.lab JOIN dbo.InstrumentModel m ON m.model_name=v.model;
    INSERT dbo.AppRole(code) VALUES('USER'),('MANAGER'),('ADMIN'),('AUDITOR');
    DECLARE @lab int=(SELECT id FROM dbo.Lab WHERE name=N'光学表征实验室');
    INSERT dbo.AppUser(username,password_hash,display_name,lab_id,status) VALUES
    (N'student','210000$m4Olvo3iVbbvDKmbNXaI1w==$FfYQV2TTmFULhV8bxsJK3a/HPXG8JdUnb0erg9Qqml0=',N'林予安',@lab,'ACTIVE'),
    (N'student2','210000$4KOsU3P8I8dKMILs0U2Wyw==$59/Fn2YQsJN65oa8PxXDLDYxLlpUSI2RyO0iXsKBmp4=',N'陈知远',@lab,'ACTIVE'),
    (N'manager','210000$9ynYrkUMbIbaEyBluyIHHA==$jIno6ehAyRLsH1KMttBJHjWnK8S664Q71eQOie3+bMA=',N'周老师',@lab,'ACTIVE'),
    (N'admin','210000$ci2qxCdtdU+tn6iqusNvxQ==$C7gnYLLyjfy1k4TUF0TiiBCNvBbMQUBIRfIBQ5xbUBY=',N'系统管理员',NULL,'ACTIVE'),
    (N'auditor','210000$PYqmhtCLdBQJ6OuSJtohaA==$Vl2q8imTaA5SF5e93AijppVRJcBiYZy4a+1CJvm7ioo=',N'安全审计员',NULL,'ACTIVE');
    INSERT dbo.UserRole(user_id,role_id)
    SELECT u.id,r.id FROM dbo.AppUser u JOIN dbo.AppRole r ON r.code=CASE u.username
        WHEN 'admin' THEN 'ADMIN' WHEN 'manager' THEN 'MANAGER' WHEN 'auditor' THEN 'AUDITOR' ELSE 'USER' END;
    DECLARE @today datetime2(0)=CONVERT(date,SYSDATETIME());
    INSERT dbo.OpenSlot(instrument_id,starts_at,ends_at)
    SELECT i.id,DATEADD(hour,h.h,DATEADD(day,d.n,@today)),DATEADD(hour,h.h+2,DATEADD(day,d.n,@today))
    FROM dbo.Instrument i CROSS JOIN (VALUES(-34),(-26),(-17),(-10),(-5),(-2),(-1)) d(n) CROSS JOIN (VALUES(9),(14)) h(h);
    DECLARE @student int=(SELECT id FROM dbo.AppUser WHERE username=N'student'),
            @student2 int=(SELECT id FROM dbo.AppUser WHERE username=N'student2'),
            @manager int=(SELECT id FROM dbo.AppUser WHERE username=N'manager'),
            @admin int=(SELECT id FROM dbo.AppUser WHERE username=N'admin');
    INSERT dbo.Booking(slot_id,user_id,purpose,status,created_at)
    SELECT s.id,IIF(s.id%2=0,@student,@student2),N'历史样品测量（演示数据）',
           IIF(i.asset_code=N'OPT-001' AND s.starts_at=DATEADD(hour,9,DATEADD(day,-1,@today)),'APPROVED','COMPLETED'),
           DATEADD(day,-2,s.starts_at)
    FROM dbo.OpenSlot s JOIN dbo.Instrument i ON i.id=s.instrument_id
    WHERE (s.id+i.id)%4<>0 OR (i.asset_code=N'OPT-001' AND s.starts_at=DATEADD(hour,9,DATEADD(day,-1,@today)));
    INSERT dbo.BookingReview(booking_id,reviewer_id,decision,note,reviewed_at)
    SELECT b.id,IIF(i.lab_id=@lab,@manager,@admin),'APPROVED',N'演示记录',DATEADD(hour,1,b.created_at)
    FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id JOIN dbo.Instrument i ON i.id=s.instrument_id;
    INSERT dbo.UsageRecord(booking_id,started_at,ended_at)
    SELECT b.id,DATEADD(minute,5,s.starts_at),DATEADD(minute,-(10+b.id%30),s.ends_at)
    FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id WHERE b.status='COMPLETED';
    INSERT dbo.Maintenance(instrument_id,assignee_id,starts_at,ends_at,reason,status)
    SELECT i.id,@admin,DATEADD(day,-7,DATEADD(hour,9,@today)),DATEADD(day,-7,DATEADD(hour,12,@today)),
           N'仪器例行校准','CLOSED' FROM dbo.Instrument i WHERE i.asset_code IN (N'OPT-002',N'MAT-001');
    EXEC sys.sp_addextendedproperty @name=N'LabBookingSeed_v1',@value=N'1';
    COMMIT;
END;
GO
-- Rerunning setup extends only the demonstration instruments' published calendar.
-- Overlapping manually edited slots are respected.
DECLARE @today datetime2(0)=CONVERT(date,SYSDATETIME());
WITH days AS (SELECT 0 n UNION ALL SELECT n+1 FROM days WHERE n<14),
schedule AS (
    SELECT i.id, DATEADD(hour,h.val,DATEADD(day,days.n,@today)) starts_at,
                 DATEADD(hour,h.val+2,DATEADD(day,days.n,@today)) ends_at
    FROM dbo.Instrument i CROSS JOIN days CROSS JOIN (VALUES(9),(14),(16)) h(val)
    WHERE i.asset_code IN (N'OPT-001',N'OPT-002',N'OPT-003',N'MET-001',N'MET-002',N'MAT-001',N'MAT-002',N'ELE-001')
)
INSERT dbo.OpenSlot(instrument_id,starts_at,ends_at)
SELECT t.id,t.starts_at,t.ends_at FROM schedule t WHERE NOT EXISTS
 (SELECT 1 FROM dbo.OpenSlot s WHERE s.instrument_id=t.id AND s.starts_at<t.ends_at AND s.ends_at>t.starts_at);
GO
