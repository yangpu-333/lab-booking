"""Run a course acceptance session against the local running service."""
import concurrent.futures
import datetime as dt
import http.cookiejar
import io
import json
import os
import uuid
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
URL = "http://127.0.0.1:" + os.getenv("LAB_PORT","8765") + "/api/"
run = uuid.uuid4().hex[:8]
observed = []

class Client:
    def __init__(self, user=None):
        self.http = urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        if user: self.post("login",username=user,password="LabDemo2026!")

    def request(self, route, fields, post=False, raw=False):
        data=urllib.parse.urlencode(fields).encode()
        target=URL+route
        if not post and fields: target+="?"+data.decode()
        try:
            with self.http.open(target,data if post else None,timeout=40) as res:
                body=res.read()
                return body if raw else json.loads(body)["data"]
        except urllib.error.HTTPError as exc:
            payload=exc.read().decode()
            raise RuntimeError((exc.code,json.loads(payload).get("error",payload))) from None
    def get(self,route,**fields): return self.request(route,fields)
    def post(self,route,**fields): return self.request(route,fields,True)

def denied(fn,*codes):
    try: fn()
    except RuntimeError as err:
        status,reason=err.args[0]
        assert status in codes,(status,reason)
        return status
    raise AssertionError("Expected rejection")

def record(label,result):
    observed.append({"item":label,"observed":result})
    print(label,result,flush=True)

def main():
    anon,admin,student,second,manager,auditor=[Client(x) for x in (None,"admin","student","student2","manager","auditor")]
    opt=anon.get("options"); lab=next(x["id"] for x in opt["labs"] if x["name"]=="光学表征实验室")
    user="verify_"+run; pwd="Demo!"+uuid.uuid4().hex[:12]
    anon.post("register",username=user,password=pwd,display_name="验收申请人",lab_id=lab)
    rejected=denied(lambda:anon.post("login",username=user,password=pwd),401,403)
    pending=next(x for x in admin.get("users") if x["username"]==user)
    admin.post("user-review",id=pending["id"],status="ACTIVE",role="USER")
    anon.post("login",username=user,password=pwd)
    record("注册、待审拦截、账号审核、登录",f"待审 HTTP {rejected}，审核后身份 {anon.get('session')['role']}")
    page=student.get("catalog",q="显微",lab_id=lab,sort="asset_code",page=1,size=1)
    assert len(page["items"])==1 and page["total"]>=2
    page2=student.get("catalog",q="显微",lab_id=lab,sort="asset_code",page=2,size=1)
    assert page["items"][0]["id"]!=page2["items"][0]["id"]
    record("组合筛选、排序、跳页",f"{page['total']} 个匹配，第 1、2 页资产编号分别为 {page['items'][0]['asset_code']}、{page2['items'][0]['asset_code']}")
    item=student.get("catalog",q="OPT-001")["items"][0]
    detail=student.get("detail",id=item["id"])
    slot=detail["slots"][-1]
    book1=student.post("book",slot_id=slot["id"],purpose="课程并发验收 "+run)["id"]
    book2=second.post("book",slot_id=slot["id"],purpose="同一时段申请 "+run)["id"]
    def review(pair):
        client,booking=pair
        try:
            client.post("review",booking_id=booking,decision="APPROVED",note="并发验收")
            return (booking,200)
        except RuntimeError as err: return (booking,err.args[0][0])
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        outcomes=list(pool.map(review,[(manager,book1),(admin,book2)]))
    assert sorted(code for _,code in outcomes)==[200,409],outcomes
    winner=next(b for b,s in outcomes if s==200); other=next(b for b,s in outcomes if s==409)
    owned={x["id"] for x in student.get("bookings")}
    assert book1 in owned and book2 not in owned
    record("双会话审批及归属隔离",f"预约 {book1}、{book2}；批准 {winner}，另一申请返回 HTTP 409；个人列表仅含本人申请")
    denied(lambda:manager.post("maintain",instrument_id=item["id"],starts_at=slot["starts_at"],ends_at=slot["ends_at"],reason="冲突测试"),409)
    manager.post("review",booking_id=other,decision="REJECTED",note="时段已分配")
    admin.post("cancel",booking_id=winner)
    work=manager.post("maintain",instrument_id=item["id"],starts_at=slot["starts_at"],ends_at=slot["ends_at"],reason="验收排期 "+run)["id"]
    excluded={s["id"] for s in student.get("detail",id=item["id"])["slots"]}
    assert slot["id"] not in excluded
    denied(lambda:student.post("book",slot_id=slot["id"],purpose="检查维修占用"),409)
    manager.post("close-maintenance",maintenance_id=work)
    assert slot["id"] in {s["id"] for s in student.get("detail",id=item["id"])["slots"]}
    record("预约与维保双向互斥",f"预约占用时开单失败；工单 {work} 开启后不可约，关闭后时段恢复")
    saved=admin.post("save",kind="category",name="验收临时类别 "+run)["id"]
    admin.post("save",kind="category",id=saved,name="验收已改名 "+run)
    assert any(x["id"]==saved and "已改名" in x["name"] for x in admin.get("dataset",kind="category"))
    admin.post("remove",kind="category",id=saved)
    assert not any(x["id"]==saved for x in admin.get("dataset",kind="category"))
    record("基础表增删改查","类别新增、改名、读取、删除均成功")
    xml=admin.request("export-xml",{},raw=True); profile=ET.fromstring(xml)
    repeat=admin.post("import-xml",xml=xml.decode())
    assert repeat["added"]==0
    sample=(ROOT/"data/import-example.xml").read_text(encoding="utf-8").replace("Scope-100","Scope-"+run)
    assert admin.post("import-xml",xml=sample)["added"]==1
    assert admin.post("import-xml",xml=sample)["skipped"]==1
    candidate=next(x for x in admin.get("candidates") if x["model_name"]=="Scope-"+run)
    assert not student.get("catalog",q="CAT-"+str(candidate["id"]))["items"]
    admin.post("review-candidate",id=candidate["id"],decision="APPROVED",labId=lab,categoryId=opt["categories"][0]["id"])
    assert student.get("catalog",q="CAT-"+str(candidate["id"]))["items"]
    record("XML 往返、去重及审核发布",f"导出 {len(profile)} 条型号；候选 {candidate['id']} 审核后成为可查资产")
    shot=admin.post("sync-catalog",mode="snapshot")
    assert shot["added"]+shot["skipped"]==4
    assert admin.post("sync-catalog",mode="snapshot")["added"]==0
    record("离线目录自动解析","读取 4 条；重复运行新增 0 条")
    try:
        live=admin.post("sync-catalog",mode="live")
        assert live["added"]+live["skipped"]>=4
        record("在线获取公开仪器目录",f"新增 {live['added']}、跳过 {live['skipped']}")
    except RuntimeError as exc:
        record("在线获取公开仪器目录","本次请求未成功 "+str(exc))
    bk=next((b for b in manager.get("bookings") if b["status"]=="APPROVED" and dt.datetime.fromisoformat(b["ends_at"])<dt.datetime.now()),None)
    if bk:
        manager.post("complete",booking_id=bk["id"],started_at=bk["starts_at"],ended_at=bk["ends_at"])
        record("实际使用与结单",f"历史预约 {bk['id']} 已登记并结单")
    overall=student.get("stats"); campus=student.get("stats",campus_id=item["campus_id"])
    branch=student.get("stats",campus_id=item["campus_id"],lab_id=item["lab_id"])
    leaf=student.get("stats",campus_id=item["campus_id"],lab_id=item["lab_id"],instrument_id=item["id"])
    assert overall["groups"] and campus["groups"] and branch["groups"] and leaf["records"]
    word=student.request("report-word",{"instrument_id":item["id"]},raw=True)
    with zipfile.ZipFile(io.BytesIO(word)) as archive:
        body=archive.read("word/document.xml").decode()
        assert "实际机时" in body and "当前范围" in body
    record("统计、钻取与 Word 下载",f"全部范围 {overall['summary']['booking_count']} 笔预约，单台范围 {leaf['summary']['booking_count']} 笔；DOCX 可解析")
    restricted=denied(lambda:student.get("audit"),403)
    result=auditor.get("audit",action="audit",result="DENIED")
    assert result["total"]>0 and result["summary"]
    record("日志查询及动作统计",f"学生访问返回 {restricted}，审计员检索到 {result['total']} 条对应拒绝记录")
    admin.post("user-review",id=pending["id"],status="REJECTED",role="USER")
    assert anon.get("session") is None
    record("撤销账号即时生效","原会话在复查时失效")
    path=ROOT/"docs"/"HTTP验收记录.json"
    path.write_text(json.dumps({"time":dt.datetime.now().isoformat(timespec="seconds"),"tag":run,"results":observed},ensure_ascii=False,indent=2),encoding="utf-8")

if __name__=="__main__": main()
