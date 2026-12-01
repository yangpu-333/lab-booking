# 高校实验室仪器共享预约与维保系统

本项目使用 Java 17 和 SQL Server，实现仪器目录、时段、预约审批、维修排期、目录审核、统计和审计。示例校区、账号与业务记录供课程演示。

## 启动

在本项目目录运行 PowerShell 命令。

```powershell
.\start.ps1 -Install
```

打开 [仪器共享工作台](http://127.0.0.1:8765/)。按 Ctrl+C 停止服务。数据库已安装时可运行 `.\start.ps1`。安装会按当前日期补齐未来演示时段。数据库名为 `LabBookingCourse`，使用当前 Windows 身份连接本机 TCP 1433。

| 本机依赖 | 用途与配置 |
| --- | --- |
| Java 17 | 默认从 `C:\Program Files\Java\jdk-17` 启动。另有安装路径时可设置 `LAB_JDK` |
| SQL Server 和 sqlcmd | 安装和校验数据库。服务连接可用 `LAB_JDBC_URL` 覆盖 |
| JDBC 13.4 | 默认使用 DBeaver 缓存内的 `mssql-jdbc-13.4.0.jre11.jar` 与同版本 x64 身份验证 DLL。另有目录时设置 `LAB_DRIVER_DIR` |
| Pandoc | 系统下载 .docx 报表时使用 PATH 中的 pandoc |

端口可通过 `-Port` 修改。安装与演示脚本在 `db`，前端在 `web`，后端在 `src`。

## 演示登录

本地预置账号共用教学密码 `LabDemo2026!`。

| 账号 | 角色 |
| --- | --- |
| student、student2 | 预约者，用于演示两份独立的同一时段申请 |
| manager | 光学表征实验室管理员 |
| admin | 系统管理员 |
| auditor | 安全审计员 |

## 报告与验收

- [现场演示步骤](docs/现场演示.md)
- [系统设计报告](docs/系统设计报告.docx)
- [系统实现总结报告](docs/系统实现总结报告.docx)
- [答辩演示](docs/答辩演示.pptx)
- [HTTP 实测记录](docs/HTTP验收记录.json)
- [SQL 实测记录](docs/SQL验收记录.txt)

数据库可通过启动命令中的 `-Install` 参数从 SQL 脚本重建。需要备份时，在本项目目录运行 `.\db\backup.ps1`，脚本会生成并校验本机的 `db/LabBookingCourse.bak`。

`python -X utf8 db/verify.py` 执行数据库约束、并发、权限及审计测试。`python -X utf8 tools/verify_http.py` 对已启动的系统执行业务验收，并保留有验收标识的业务记录。HTTP 测试默认使用 8765，可通过环境变量 `LAB_PORT` 选择其他端口。

外部目录来源为河南师范大学分析测试中心的公开仪器清单。在线同步只抽取仪器名称、型号及厂家。离线采集用随附四行样本，使用相同解析逻辑。采集候选需要管理员审核后才进入本系统仪器台账。[公开设备通知](https://www.htu.edu.cn/fxcs/_t4743/2025/1218/c23226a366699/page.htm)
