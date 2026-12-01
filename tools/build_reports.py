"""Build the two course reports from the project schema and its verified run evidence."""
from pathlib import Path
import json
import re
from PIL import Image, ImageDraw, ImageFont
from docx import Document
from docx.shared import Cm, Pt, RGBColor
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.enum.text import WD_ALIGN_PARAGRAPH

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
FIG = ROOT / "build" / "figures"
FIG.mkdir(parents=True, exist_ok=True)
FONT = "Microsoft YaHei"
INK = "#173446"
TEAL = "#07695F"
sql = (ROOT / "db/schema.sql").read_text(encoding="utf-8-sig")
tables = {}
for name, definition in re.findall(r"CREATE TABLE dbo\.(\w+)\s*\((.*?)\n\);", sql, re.S):
    columns = []
    for line in definition.splitlines():
        match = re.match(r"\s*(\w+)\s+((?:n?varchar|datetime2)\(\d+\)|int)(.*)", line, re.I)
        if match:
            field, typ, constraints = match.groups()
            columns.append((field, typ, constraints))
    tables[name] = columns

DATA = {
 "Campus":("校区","id；name","校区名称唯一。"),
 "Lab":("实验室","id；(campus_id, name)","实验室名称在校区内唯一。"),
 "Category":("仪器类别","id；name","每种类别有一个名称。"),
 "InstrumentModel":("仪器型号","id；(brand, model_name)","厂牌与型号确定类别，同型仪器共用型号记录。"),
 "Instrument":("仪器实物","id；asset_code","一机一资产编号，登记型号、实验室、名称及说明。"),
 "AppUser":("平台用户","id；username","用户名唯一。所属实验室用于管理范围校验。"),
 "AppRole":("角色","id；code","角色代码唯一，限定为四种内置角色。"),
 "UserRole":("用户角色联系","(user_id, role_id)","全键联系，仅保存谁被授予哪种角色。"),
 "OpenSlot":("开放时段","id；(instrument_id, starts_at)","一台仪器在一个起点只发布一个时段。"),
 "Booking":("预约单","id","申请人的用途和状态属于该笔申请。已取消后允许重提。"),
 "BookingReview":("预约审核记录","id；booking_id","每张申请至多一次审核，保留决定及经办人。"),
 "UsageRecord":("实际使用记录","id；booking_id","每笔已结单预约对应一次实际使用区间。"),
 "Maintenance":("维修工单","id","记录仪器、责任人、计划时间、原因及关闭状态。"),
 "CatalogCandidate":("目录候选","id；source_key","按名称、品牌、型号生成去重键。保留采集时原始事实和发布去向。"),
 "AuditLog":("审计事件","id","每行是一次独立事件，记录动作、对象、结果详情与发生时间。"),
}
labels = dict(id="行标识",name="名称",campus_id="所属校区",category_id="仪器类别",brand="厂牌",model_name="型号名称",model_id="型号",lab_id="归属实验室",asset_code="资产编号",description="用途说明",username="登录名",password_hash="带盐口令摘要及迭代参数",display_name="显示姓名",status="生命周期状态",code="角色代码",user_id="关联用户",role_id="关联角色",instrument_id="目标仪器",starts_at="计划起点",ends_at="计划终点",slot_id="申请时段",purpose="使用目的",created_at="申请时间",booking_id="对应预约",reviewer_id="审核人",decision="审核决定",note="审核意见",reviewed_at="审核时间",started_at="实际开始",ended_at="实际结束",assignee_id="维修责任人",reason="维修原因",source_url="来源地址或 XML 标记",source_key="候选去重键",published_instrument_id="发布后的仪器",actor_id="操作者，可为系统事件",action="动作类型",target="对象或接口",detail="结果或详情",occurred_at="事件时间")

def style_font(style, size=10):
    style.font.name = FONT
    style.font.size = Pt(size)
    style._element.get_or_add_rPr().rFonts.set(qn("w:eastAsia"), FONT)

def new_doc(title):
    d = Document()
    s = d.sections[0]
    s.page_width, s.page_height = Cm(21), Cm(29.7)
    s.top_margin, s.bottom_margin, s.left_margin, s.right_margin = Cm(1.9), Cm(1.8), Cm(2.1), Cm(2.1)
    for key, size in [("Normal",10.5),("Title",25),("Heading 1",19),("Heading 2",13)]:
        st = d.styles[key]; style_font(st,size)
        st.font.color.rgb = RGBColor.from_string("142E38" if key != "Title" else "000000")
        st.paragraph_format.space_after=Pt(5)
        st.paragraph_format.space_before=Pt(5 if key.startswith("Heading") else 0)
    st=d.styles["Title"]
    border=st._element.find(".//"+qn("w:pBdr"))
    if border is not None: border.getparent().remove(border)
    normal=d.styles["Normal"].paragraph_format
    normal.line_spacing=1.25
    foot=s.footer.paragraphs[0]; foot.alignment=WD_ALIGN_PARAGRAPH.RIGHT
    foot.add_run("高校实验室仪器共享预约与维保系统     ·     ")
    field=OxmlElement("w:fldSimple"); field.set(qn("w:instr"),"PAGE"); foot._p.append(field)
    d.core_properties.title=title; d.core_properties.author="LabBooking 课程设计"
    d.add_paragraph("高校实验室仪器共享预约与维保系统",style="Title")
    d.add_heading(title,1)
    return d

def page(d,title):
    heading=d.add_heading(title,1)
    heading.paragraph_format.page_break_before=True
def para(d,text): d.add_paragraph(text)
def table(d, headers, rows, widths=None, size=9):
    t=d.add_table(rows=0,cols=len(headers)); t.style="Light Shading Accent 1"
    if widths:
        t.autofit=False
        for c,w in zip(t.columns,widths): c.width=Cm(w)
    for i,row in enumerate([headers,*rows]):
        cells=t.add_row().cells
        for j,(cell,val) in enumerate(zip(cells,row)):
            if widths: cell.width=Cm(widths[j])
            p=cell.paragraphs[0]; pf=p.paragraph_format; pf.space_after=Pt(2); pf.space_before=Pt(2); pf.line_spacing=1.05
            run=p.add_run(str(val)); run.font.size=Pt(size); run.bold=i==0
            run.font.color.rgb=RGBColor.from_string("FFFFFF" if i==0 else "173446")
            sh=OxmlElement("w:shd"); sh.set(qn("w:fill"),"196E68" if i==0 else ("F0F6F5" if i%2 else "FFFFFF")); cell._tc.get_or_add_tcPr().append(sh)
        if i==0: t.rows[0]._tr.get_or_add_trPr().append(OxmlElement("w:tblHeader"))
    return t

def path_figure(key, rows, caption, kind="relation"):
    """Each row is a directed, labelled path. Repeated nodes denote the same entity."""
    w=1500; rh=110
    img=Image.new("RGB",(w,80+rh*len(rows)),"white"); draw=ImageDraw.Draw(img)
    font=lambda size: ImageFont.truetype("C:/Windows/Fonts/msyh.ttc",size)
    draw.text((12,12),caption,font=font(26),fill=TEAL)
    for i,items in enumerate(rows):
        y=69+i*rh; nodes=items[::2]; rel=items[1::2]
        width=255 if len(nodes)>2 else 325
        left=[12+int((w-width-24)*j/(len(nodes)-1)) for j in range(len(nodes))]
        for j,node in enumerate(nodes):
            x=left[j]; fill="#E1F2EB" if j%2==0 else "#E6EFF4"
            draw.rounded_rectangle((x,y,x+width,y+58),radius=9,fill=fill,outline="#65908F",width=2)
            draw.text((x+width/2,y+29),node,anchor="mm",font=font(28),fill=INK)
        for j,label in enumerate(rel):
            a,b=left[j]+width,left[j+1]; mid=y+34
            draw.line((a,mid,b-5,mid),fill=TEAL,width=3)
            draw.polygon([(b-12,mid-6),(b,mid),(b-12,mid+6)],fill=TEAL)
            draw.text(((a+b)/2,mid-22),label,anchor="mm",font=font(21),fill=INK)
    file=FIG/(key+".png"); img.save(file); return file

def pic(d,path,width=16.8):
    p=d.add_paragraph(); p.alignment=WD_ALIGN_PARAGRAPH.CENTER; p.add_run().add_picture(str(path),width=Cm(width))
def cap(d,s):
    p=d.add_paragraph(); p.alignment=WD_ALIGN_PARAGRAPH.CENTER; p.add_run(s).italic=True

def design():
    d=new_doc("系统设计报告")
    para(d,"面向共享仪器的使用人和管理人员，系统把可预约时段、审批结果和维修计划放在同一个数据库内。学生提交申请时可以看到可用时段，管理员作出批准决定时再次核验占用。两次核验之间允许其他人申请同一台仪器。")
    d.add_heading("用户、输入和可见结果",2)
    table(d,["使用者","主要输入","输出与权限范围"],[
        ("预约用户","注册资料、使用目的、时段","查询目录和对比，查看或取消本人预约"),
        ("实验室管理员","审批意见、实际机时、维修区间","管理本实验室仪器和业务记录"),
        ("系统管理员","账号角色、主数据、候选目录","账号审核授权、目录发布、跨实验室管理"),
        ("审计员","动作、人员和日期筛选","浏览审计日志、统计结果和业务明细")],[3.1,5.0,8.7])
    d.add_heading("业务范围与验收条件",2)
    para(d,"一次申请选择一个公开时段。一个时段可有多份待审申请，最多产生一份占用。申请人、审批人、实际使用记录和审计事件可以沿同一预约号追溯。维修工单按时间区间阻止相交预约；相邻区间可以共用端点。")
    para(d,"统计提供位置钻取、按月和类别汇总，实际机时取使用区间。外部目录保留来源和审核状态，管理员发布后才能进入仪器台账。教学数据覆盖两个校区；校区、用户和业务记录均为演示数据。")
    page(d,"需求分析与数据流图")
    pic(d,path_figure("dfd",[
      ["申请人","注册资料","账号审核","授权资料","D1 用户与角色"],
      ["公开清单或 XML","设备字段","目录采集","候选记录","D2 待审目录"],
      ["系统管理员","发布决定","目录审核","仪器型号与实物","D3 设备台账"],
      ["申请人","时段、用途","提交预约","待审单","D4 时段与预约"],
      ["实验室管理员","决定、机时","审批与结单","审核、使用记录","D5 审核与使用"],
      ["实验室管理员","维修区间","维保排期","计划工单","D6 维修工单"],
      ["业务与访问处理","操作事件","审计记录","动作与结果","D7 审计日志"],
      ["D3 至 D6","业务事实","统计分析","图表、Word","登录用户"]],"外部参与者、处理过程及数据存储"))
    para(d,"审批过程读取 D3 的仪器归属、D4 的时段和预约及 D6 的未关闭工单，再更新 D4、写入 D5。目录审核从 D2 读取待审记录，同时写回发布结果。账号审核与各业务接口读取 D1 的会话身份和角色。审计员按条件读取 D7。")
    page(d,"概念模式与实体联系")
    pic(d,path_figure("er1",[
      ["校区","包含 1∶N","实验室","配备 1∶N","仪器"],
      ["仪器类别","归类 1∶N","仪器型号","实例化 1∶N","仪器"],
      ["实验室","归属 1∶N","用户","被授予 1∶N","用户角色"],
      ["角色","对应 1∶N","用户角色"],
      ["仪器","发布 1∶N","开放时段","接受 1∶N","预约单"],
      ["用户","提出 1∶N","预约单","审核 1∶0..1","预约审核记录"],
      ["预约单","结单 1∶0..1","实际使用记录"],
      ["仪器","维保 1∶N","维护工单"]],"E–R 图　同名节点代表同一个实体"))
    para(d,"每份预约审核记录由一名用户经办，每张维修工单由一名用户负责。目录候选关联零或一名审核人、零或一台发布后的仪器。每个审计事件可关联一名用户。用户可无所属实验室。15 个关系中，用户角色为联系表，其余 14 个对象分别对应基本表。")
    # Add the remaining nodes visually, including optional participation.
    pic(d,path_figure("er2",[
      ["用户","审核 1∶N","目录候选","发布为 0..1","仪器"],
      ["用户","经办 1∶N","预约审核记录"],
      ["用户","负责 1∶N","维护工单"],
      ["用户","产生 1∶N","审计事件"]],"候选目录与审计"))
    groups=[["Campus","Lab","Category","InstrumentModel","Instrument"],
            ["AppUser","AppRole","UserRole","OpenSlot","Booking"],
            ["BookingReview","UsageRecord","Maintenance"],
            ["CatalogCandidate","AuditLog"]]
    for group in groups:
        page(d,"数据元素表 · "+DATA[group[0]][0]+"等")
        rows=[]
        for name in group:
            for field,typ,constraints in tables[name]:
                fk=re.search(r"REFERENCES dbo\.(\w+)",constraints)
                check=("→ "+fk.group(1)+".id") if fk else ""
                null="可空" if re.search(r"^\s+NULL\b",constraints) else "必填"
                rule="标识主键" if "IDENTITY" in constraints else null
                if " UNIQUE" in constraints: rule+=" 唯一"
                rows.append((name,field,typ,labels.get(field,field),rule+" "+check))
        table(d,["关系","字段","SQL 类型","含义","约束与外键"],rows,[3.2,3.7,2.3,3.6,4],8.5)
        para(d,"完整取值、复合候选键和条件唯一性见逻辑模式及随附 schema.sql。时间精确到秒，数据库使用本机业务时间。")
    for block,group in enumerate([list(DATA)[:8],list(DATA)[8:]]):
        page(d,"逻辑模式与第三范式"+("（一）" if block==0 else "（二）"))
        para(d,"每行列出的每个候选键均函数决定该关系的全部非主属性。按本系统业务约束，非平凡函数依赖的决定项为超键，或被决定项为主属性；据此逐表达到第三范式。")
        table(d,["关系","候选键","函数依赖的业务依据"],[(key,DATA[key][1],DATA[key][2]) for key in group],[4.0,5.3,7.5],9.5)
        if block==0:
            para(d,"用户与角色通过复合主键建立联系；联系表不含仅依赖用户或仅依赖角色的描述列。实物仅保存型号键，厂牌和型号类别从型号表取得。实验室保存校区键，仪器不重复记录校区名。")
        else:
            para(d,"预约通过 slot_id 获取仪器与排期，通过 user_id 获取申请人。审核决定是历史事实，当前状态还可能转为已完成或已取消。目录候选保存外部来源提供的快照，审核前不会推断与本地资产的关系。用时、通过率和统计汇总由查询计算。")
    d.save(DOCS/"系统设计报告.docx")

def implementation():
    d=new_doc("系统实现总结报告")
    para(d,"系统实现了仪器台账、可用时段、预约审批、维修占用和实际机时登记。Java 17 服务以 JDBC 访问 SQL Server。浏览器按角色显示入口，数据库承担预约竞争、时段约束和状态变更审计。")
    table(d,["环境","实现"],[
      ("数据库与客户端","SQL Server 2025 Developer，DBeaver 26.2.2、sqlcmd"),
      ("服务端","JDK 17，JDK HTTP Server，Microsoft JDBC 13.4，Windows 集成身份验证"),
      ("浏览器与文件","原生 HTML、CSS、JavaScript；XML 目录，Pandoc Word 导出"),
      ("演示地址","http://127.0.0.1:8765/，独立数据库 LabBookingCourse")],[4.0,12.8])
    d.add_heading("系统功能结构图",2)
    pic(d,path_figure("modules",[
      ["仪器目录","浏览、对比","查时段","提交申请","预约工作台"],
      ["审批与维保","处理本室","业务过程","状态变化","审计事件"],
      ["数据管理","新增或采集","候选审核","通过发布","仪器目录"],
      ["统计分析","条件过滤","图表与钻取","相同口径","Word 报表"],
      ["账号管理","注册审核","角色分配","权限复查","审计查询"]],"浏览器工作台的五个功能分支"))
    para(d,"安装脚本检查数据库标识，按结构、过程、种子及授权顺序配置。再次安装会扩展未来演示时段，保留现有业务数据。Windows 上运行 start.ps1 -Install 即可编译并启动。")
    page(d,"基本表与物理约束")
    para(d,"基本表定义与逐列数据元素表见系统设计报告。安装入口按 schema.sql、workflow.sql、seed.sql 和 roles.sql 顺序执行。以下列出需要在答辩时说明的约束与索引。")
    table(d,["对象","设计与验证点"],[
      ("实体键","14 张实体表使用 int 标识主键，UserRole 使用 (user_id, role_id) 复合主键。外键约束维护实体之间的关系。"),
      ("主数据备用键","Campus.name、Category.name、Instrument.asset_code、AppUser.username 等唯一。实验室按校区与名称唯一，型号按厂牌与型号唯一。"),
      ("时段完整性","OpenSlot 保证起点早于终点及仪器与起点唯一。触发器校验时段相交，并禁止移动已有预约的时段。"),
      ("审批与结单","预约状态限定于五个阶段。BookingReview.booking_id、UsageRecord.booking_id 唯一，分别定位一份审批意见和一份实际使用记录。"),
      ("条件唯一索引","UX_Booking_Occupied 对 APPROVED、COMPLETED 强制一时段一占用。UX_Booking_ActiveRequest 限制同一时段与用户的活动申请。"),
      ("查询索引","IX_Booking_User 支持本人预约。IX_Maintenance_Interval 支持仪器区间筛查。IX_AuditLog_ActorTime 和 IX_AuditLog_Time 支持人员与时间查询。"),
      ("目录与审计","CatalogCandidate.source_key 唯一。状态约束要求审核人员、审核时间及发布对象与审核决定一致。审计事件按时间记录。")],[4.15,12.65])
    d.add_heading("对象恢复",2)
    para(d,"在本机可执行 db/install.ps1 创建完整结构及样本，也可用随附 SQL Server 后备副本恢复课程数据库。种子分两部分，首批主数据只加载一次，演示排期可续期。")
    page(d,"用户外模式与权限")
    table(d,["人员","外模式与作用范围","允许的操作"],[
      ("普通预约者","vInstrumentCatalog、vMyBookings；本人预约","查询、申请、取消本人可取消预约"),
      ("实验室管理员","vLabQueue；所属实验室","本室审批、结单、维保、设备与时段维护"),
      ("系统管理员","全库队列及 vSecurityAudit","审核账号、分配权限、维护台账及发布目录"),
      ("安全审计员","vSecurityAudit；全局查询范围","查询访问或操作事件及按类型、结果汇总"),
      ("HTTP 服务","lab_web / lab_service","仅授予页面所需主数据及过程权限；预约核心表由过程写入")],[3.6,6.9,6.3])
    para(d,"口令采用 PBKDF2-HMAC-SHA256 与独立随机盐，客户端使用 HttpOnly 会话 Cookie。每次 HTTP 请求复查用户状态及角色，应用将认证用户置入 SQL 会话上下文。SQL 过程再次核对申请人与实验室权限。数据库课程角色可用 EXECUTE AS USER 核验。")
    para(d,"访问审计记录接口、身份、时间与结果。预约触发器记录状态迁移，维修过程记录开单及关闭。失败访问的 HTTP 记录独立于业务事务，批准事务回滚时不会留下成功审批记录。")
    page(d,"数据库对象与关键技术")
    table(d,["对象","职责与调用来源"],[
      ("CreateBooking / CancelBooking","提交前检查函数返回的可约时段。取消时核对申请人或管理范围，并检查时段尚未开始。"),
      ("ReviewBooking","取得仪器级事务锁后复查待审状态与冲突。批准和审核记录在同一事务提交。"),
      ("CompleteBooking","核对已批准状态和实际起止，写入 UsageRecord 并更新为 COMPLETED。"),
      ("CreateMaintenance / CloseMaintenance","与审批共用仪器事务锁。维修开单检查相交预约和已开工单，关闭后释放排期占用。"),
      ("tr_BookingAudit / tr_OpenSlotIntegrity","使用 inserted 与 deleted 集合记录状态变化，或校验时段约束。"),
      ("AvailableSlots / HasRole / CanManage","返回未来可约时段并核验角色及管理范围。")],[6.25,10.55])
    d.add_heading("并发与统计口径",2)
    para(d,"审批和维修以仪器 ID 为锁资源，使用 sp_getapplock 的事务锁。并发审批按顺序进入冲突检查，唯一索引限制同一时段只存在一份有效占用。时间相交条件为 A 起点早于 B 终点且 A 终点晚于 B 起点。")
    para(d,"预约数按预约时段日期统计。通过率按批准决定数除以已审核数。机时和维修计划时长取各区间与筛选范围的交集，并在月界拆分。分钟按聚合后的秒数整除 60。Word 与网页复用相同统计查询。")
    page(d,"运行实例与功能验收")
    path=DOCS/"HTTP验收记录.json"
    if path.exists():
        evidence=json.loads(path.read_text(encoding="utf-8"))
        table(d,["用例","真实 HTTP 验收记录"],[(x["item"],x["observed"]) for x in evidence["results"]],[6.3,10.5],8.8)
        para(d,"验收时间 "+evidence["time"].replace("T"," ")+"。并发请求由两个独立的浏览器会话对应的 Cookie 身份发起。")
    para(d,"数据库验收使用独立 sqlcmd 会话。两笔待审申请同时批准时，一笔提交，另一笔返回 50113。另验证了维修互斥、管理范围、预约归属、审核人归属和服务身份直接写入预约基表受限。")
    for file, title, caption in [
        ("catalog","多条件查询与仪器对比","目录按校区和类别筛选，仪器支持详情和并排对比。"),
        ("bookings","预约审批页面","实验室管理员查看本室队列，填写审批意见并提交。"),
        ("stats","统计钻取与 Word 导出","页面呈现所选区域的预约、实际机时和维修计划时长。"),
        ("audit","审计日志与统计","可按操作者、动作、结果和日期筛查事件。"),
    ]:
        image=DOCS/"screens"/(file+".png")
        if image.exists():
            if file in ("catalog","stats"): page(d,title)
            else: d.add_heading(title,2)
            pic(d,image,14.4); cap(d,caption)
    page(d,"源程序说明与实现体会")
    table(d,["文件","职责"],[
      ("Server.java","HTTP 路由、认证、连接降权、会话、审计与通用 JDBC 查询"),
      ("Domain.java","目录、用户、预约与维保路由，数据维护和事件查询"),
      ("Reports.java","对关联事实按位置、类别和月份聚合，提供统一的统计口径"),
      ("Exchange.java","安全 XML 解析、HTML 目录采集、候选事务、Word 导出"),
      ("web/index.html、styles.css、app.js","工作台页面、交互、图表、文件下载"),
      ("db/","数据库定义、工作流、权限、样本、安装与验证脚本"),
      ("tools/verify_http.py","使用独立会话执行应用层验收并保存结果")],[6.0,10.8])
    para(d,"并发审批要求业务过程在持锁后复查状态，否则页面看到的可约列表可能已经过时。同时保留数据库唯一索引可约束同一时段的最终写入。导入候选与发布资产放在一笔事务内，审核失败可整体退回。")
    para(d,"设备目录、开放时段、审批意见和实际机时各有独立记录，报表可以追溯业务事实与审核决定。现场演示使用不同角色的独立会话，可核对审批结果、业务归属和审计记录。")
    para(d,"手册来源为《数据库系统原理》课程设计指导手册。公开采集来源为河南师范大学分析测试中心的开放设备公告，仅解析仪器名称、型号、厂家。")
    para(d,"https://www.htu.edu.cn/fxcs/_t4743/2025/1218/c23226a366699/page.htm")
    d.save(DOCS/"系统实现总结报告.docx")

if __name__ == "__main__":
    design()
    implementation()
