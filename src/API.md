# LabBooking HTTP API

GET /api/{action}?参数，POST /api/{action} 表单 application/x-www-form-urlencoded。所有 JSON 响应为 {ok:true,data:...} 或 {ok:false,error:"中文原因"}。同源 Cookie 会话。角色为 USER / MANAGER / ADMIN / AUDITOR。时间使用本地 YYYY-MM-DDTHH:mm。所有 id 均为整数。

|方法与 action|输入|data|
|---|---|---|
|GET session|无|未登录为 null，已登录为 {id,username,display_name,lab_id,role}|
|POST login|username,password|同 session|
|POST logout|无|true|
|POST register|username,password,display_name,lab_id|true，待审核|
|GET options|公开|{campuses:[{id,name}],labs:[{id,name,campus_id}],categories:[{id,name}],models:[{id,category_id,brand,model_name}],roles:[{id,code}]}|
|GET catalog|q,campus_id,lab_id,category_id,day(可约日期),sort(name/asset_code/lab_name),dir(asc/desc),page(1起),size(默认12上限100)|{items:[{id,name,asset_code,description,model_id,lab_id,lab_name,campus_name,category_name,brand,model_name}],total,page,size}|
|GET detail|id|目录行（同上）加 {slots:[{id,starts_at,ends_at}],usage_minutes,booking_count,maintenance_count}|
|GET bookings|普通用户仅本人，管理员或审计员所有，经理仅本实验室|[{id,slot_id,user_id,purpose,status,created_at,instrument_name,asset_code,display_name,starts_at,ends_at,review_note}]|
|POST book|slot_id,purpose|{id}|
|POST review|booking_id,decision(APPROVED/REJECTED),note|true|
|POST complete|booking_id,started_at,ended_at|true|
|POST cancel|booking_id|true|
|GET maintenance|经理仅本实验室，ADMIN/AUDITOR全部|[{id,instrument_id,instrument_name,starts_at,ends_at,reason,status,assignee_name}]|
|POST maintain|instrument_id,starts_at,ends_at,reason|{id}|
|POST close-maintenance|maintenance_id|true|
|GET users|ADMIN|[{id,username,display_name,lab_id,lab_name,status,role}]|
|POST user-review|id,status(ACTIVE/REJECTED),role(USER/MANAGER/ADMIN/AUDITOR)|true，可更新现有账号角色|
|GET dataset|kind(campus/lab/category/model/instrument/slot)|表行，字段名同数据库，不含关联名称。仅 ADMIN、MANAGER。|
|POST save|kind，加相应数据库字段。可带 id 表示更新。campus/category:name；lab:name,campus_id；model:brand,model_name,category_id；instrument:name,asset_code,description,model_id,lab_id；slot:instrument_id,starts_at,ends_at|{id}。MANAGER仅本人实验室仪器、时段|
|POST remove|kind,id|true，存在关联时拒绝|
|GET audit|actor(用户名模糊),action(动作模糊),result(OK/DENIED/ERROR),from,to(日期),page,size|{items:[{id,username,action,target,detail,occurred_at,result}],total,page,size,summary:[{action,result,count}]}，ADMIN/AUDITOR|
|GET stats|campus_id,lab_id,instrument_id,category_id,from,to(日期，可省略)，登录用户可看汇总|{summary:{booking_count,approved_count,approval_rate,usage_minutes,maintenance_minutes},groups:[{id,name,booking_count,approved_count,approval_rate,usage_minutes,maintenance_minutes}],level(campus/lab/instrument),months:[{name,...同组指标}],categories:[{name,...同组指标}],records:[{instrument_name,asset_code,booking_count,usage_minutes,maintenance_minutes}]}|
|GET candidates|ADMIN|候选目录及审核状态|
|POST sync-catalog|mode(live/snapshot)，ADMIN|{added,skipped}|
|POST import-xml|xml(UTF-8 XML 内容)，ADMIN|{added,skipped}|
|POST review-candidate|id,decision(APPROVED/REJECTED)，通过时传 labId,categoryId，ADMIN|true|
|GET export-xml|已登录|UTF-8 XML 下载|
|GET report-word|统计筛选参数，已登录|DOCX 下载|

通过率分母为已作审核决定的预约，分子为批准决定数。机时和维修计划时长分别按实际使用与计划维修区间和日期筛选窗口的交集计算。钻取通过逐级传 campus_id、lab_id、instrument_id。数据库时间使用服务器本地时间。
