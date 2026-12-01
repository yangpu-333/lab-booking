import java.sql.*;
import java.time.*;
import java.util.*;

final class Domain {
    static final String CATALOG_FROM = """
        FROM dbo.Instrument i JOIN dbo.Lab l ON l.id=i.lab_id JOIN dbo.Campus c ON c.id=l.campus_id
        JOIN dbo.InstrumentModel m ON m.id=i.model_id JOIN dbo.Category k ON k.id=m.category_id
        """;
    static final String CATALOG_FIELDS = """
        i.id,i.name,i.asset_code,i.description,i.model_id,i.lab_id,l.name AS lab_name,
        c.id AS campus_id,c.name AS campus_name,k.id AS category_id,k.name AS category_name,m.brand,m.model_name
        """;
    static boolean handle(Server.Request r) throws Exception {
        switch(r.action) {
            case "options" -> {
                r.get();
                r.json(Map.of("campuses",Server.rows(r.db,"SELECT id,name FROM dbo.Campus ORDER BY name"),
                    "labs",Server.rows(r.db,"SELECT id,name,campus_id FROM dbo.Lab ORDER BY name"),
                    "categories",Server.rows(r.db,"SELECT id,name FROM dbo.Category ORDER BY name"),
                    "models",Server.rows(r.db,"SELECT id,category_id,brand,model_name FROM dbo.InstrumentModel ORDER BY model_name"),
                    "roles",Server.rows(r.db,"SELECT id,code FROM dbo.AppRole ORDER BY id")));
            }
            case "catalog" -> {r.get(); r.json(catalog(r));}
            case "detail" -> {r.get(); r.json(detail(r));}
            case "bookings" -> {r.get(); r.json(bookings(r));}
            case "book" -> {
                r.post(); r.require("USER"); r.json(Server.rows(r.db,"EXEC dbo.CreateBooking ?,?,?",r.userId,r.id("slot_id"),r.required("purpose",300)).get(0));
            }
            case "review" -> {
                r.post(); r.require("MANAGER","ADMIN");
                if(r.p("note").length()>300) throw new Server.Problem(400,"审批意见最多 300 字");
                Server.exec(r.db,"EXEC dbo.ReviewBooking ?,?,?,?",r.userId,r.id("booking_id"),oneOf(r.p("decision"),"APPROVED","REJECTED"),r.p("note")); r.json(true);
            }
            case "complete" -> {
                r.post(); r.require("MANAGER","ADMIN"); Server.exec(r.db,"EXEC dbo.CompleteBooking ?,?,?,?",r.userId,r.id("booking_id"),timestamp(r,"started_at"),timestamp(r,"ended_at")); r.json(true);
            }
            case "cancel" -> {
                r.post(); r.require("USER","MANAGER","ADMIN"); Server.exec(r.db,"EXEC dbo.CancelBooking ?,?",r.userId,r.id("booking_id")); r.json(true);
            }
            case "maintenance" -> {
                r.get(); r.require("MANAGER","ADMIN","AUDITOR");
                String sql="SELECT m.id,m.instrument_id,i.name AS instrument_name,m.starts_at,m.ends_at,m.reason,m.status,u.display_name AS assignee_name FROM dbo.Maintenance m JOIN dbo.Instrument i ON m.instrument_id=i.id JOIN dbo.AppUser u ON u.id=m.assignee_id";
                Filter f=new Filter(); if(r.role.equals("MANAGER")) f.add("i.lab_id=?",r.labId);
                r.json(Server.rows(r.db,sql+f+" ORDER BY m.starts_at DESC,m.id DESC",f.args.toArray()));
            }
            case "maintain" -> {
                r.post(); r.require("MANAGER","ADMIN");
                r.json(Server.rows(r.db,"EXEC dbo.CreateMaintenance ?,?,?,?,?",r.userId,r.id("instrument_id"),timestamp(r,"starts_at"),timestamp(r,"ends_at"),r.required("reason",300)).get(0));
            }
            case "close-maintenance" -> {
                r.post(); r.require("MANAGER","ADMIN"); Server.exec(r.db,"EXEC dbo.CloseMaintenance ?,?",r.userId,r.id("maintenance_id")); r.json(true);
            }
            case "users" -> {
                r.get(); r.require("ADMIN");
                r.json(Server.rows(r.db,"""
                    SELECT u.id,u.username,u.display_name,u.lab_id,l.name AS lab_name,u.status,a.code AS role
                    FROM dbo.AppUser u LEFT JOIN dbo.Lab l ON l.id=u.lab_id LEFT JOIN dbo.UserRole ur ON ur.user_id=u.id
                    LEFT JOIN dbo.AppRole a ON a.id=ur.role_id ORDER BY CASE WHEN u.status='PENDING' THEN 0 ELSE 1 END,u.id
                    """));
            }
            case "user-review" -> {r.post(); r.require("ADMIN"); userReview(r); r.json(true);}
            case "dataset" -> {r.get(); r.require("MANAGER","ADMIN"); r.json(dataset(r));}
            case "save" -> {r.post(); r.require("MANAGER","ADMIN"); r.json(Map.of("id",mutate(r,false)));}
            case "remove" -> {r.post(); r.require("MANAGER","ADMIN"); mutate(r,true); r.json(true);}
            case "audit" -> {r.get(); r.require("ADMIN","AUDITOR"); r.json(audit(r));}
            default -> {return false;}
        }
        return true;
    }
    static class Filter {
        final List<String> clauses=new ArrayList<>();
        final List<Object> args=new ArrayList<>();
        void add(String clause,Object... values) {clauses.add(clause); Collections.addAll(args,values);}
        void id(Server.Request r,String column,String key) {if(!r.p(key).isBlank()) add(column+"=?",r.id(key));}
        public String toString() {return clauses.isEmpty()?" ":" WHERE "+String.join(" AND ",clauses)+" ";}
    }
    static Timestamp timestamp(Server.Request r,String field) {return Timestamp.valueOf(LocalDateTime.parse(r.p(field)));}
    static String oneOf(String value,String... values) {
        if(!Arrays.asList(values).contains(value)) throw new Server.Problem(400,"选项无效"); return value;
    }
    static Map<String,Object> catalog(Server.Request r) throws Exception {
        Filter f=new Filter();
        f.id(r,"c.id","campus_id"); f.id(r,"l.id","lab_id"); f.id(r,"k.id","category_id");
        String q=r.p("q").strip();
        if(!q.isEmpty()) {
            q="%"+like(q)+"%";
            f.add("(i.name LIKE ? OR i.asset_code LIKE ? OR m.model_name LIKE ? OR m.brand LIKE ?)",q,q,q,q);
        }
        if(!r.p("day").isBlank()) f.add("EXISTS(SELECT 1 FROM dbo.AvailableSlots(i.id,?) a)",LocalDate.parse(r.p("day")).toString());
        String column=Map.of("name","i.name","asset_code","i.asset_code","lab_name","l.name").getOrDefault(r.p("sort"),"i.name");
        return page(r,"SELECT "+CATALOG_FIELDS,CATALOG_FROM,f,column+("desc".equalsIgnoreCase(r.p("dir"))?" DESC":" ASC")+",i.id");
    }
    static String like(String literal){return literal.replace("[","[[]").replace("%","[%]").replace("_","[_]");}
    static Map<String,Object> page(Server.Request r,String fields,String from,Filter f,String order) throws SQLException {
        int size=r.opt("size",12,100);
        long total=((Number)Server.rows(r.db,"SELECT COUNT_BIG(*) n "+from+f,f.args.toArray()).get(0).get("n")).longValue();
        int requested=r.opt("page",1,Integer.MAX_VALUE);
        int page=(int)Math.min(requested, Math.max(1,(total+size-1)/size));
        List<Object> args=new ArrayList<>(f.args); args.add(((long)page-1)*size); args.add(size);
        return Map.of("items",Server.rows(r.db,fields+" "+from+f+" ORDER BY "+order+" OFFSET ? ROWS FETCH NEXT ? ROWS ONLY",args.toArray()),"total",total,"page",page,"size",size);
    }
    static Map<String,Object> detail(Server.Request r) throws SQLException {
        int id=r.id("id");
        var rows=Server.rows(r.db,"SELECT "+CATALOG_FIELDS+CATALOG_FROM+" WHERE i.id=?",id);
        if(rows.isEmpty()) throw new Server.Problem(404,"仪器不存在");
        var row=rows.get(0);
        row.put("slots",Server.rows(r.db,"SELECT id,starts_at,ends_at FROM dbo.AvailableSlots(?,NULL) ORDER BY starts_at,id",id));
        row.putAll(Server.rows(r.db,"""
            SELECT COUNT_BIG(b.id) booking_count,ISNULL(SUM(DATEDIFF_BIG(minute,u.started_at,u.ended_at)),0) usage_minutes,
                   (SELECT COUNT(*) FROM dbo.Maintenance WHERE instrument_id=?) maintenance_count
            FROM dbo.OpenSlot s JOIN dbo.Booking b ON b.slot_id=s.id LEFT JOIN dbo.UsageRecord u ON u.booking_id=b.id WHERE s.instrument_id=?
            """,id,id).get(0));
        return row;
    }
    static List<Map<String,Object>> bookings(Server.Request r) throws SQLException {
        Filter f=new Filter();
        if(r.role.equals("MANAGER")) f.add("i.lab_id=?",r.labId);
        if(r.role.equals("USER")) f.add("b.user_id=?",r.userId);
        return Server.rows(r.db,"""
            SELECT b.id,b.slot_id,b.user_id,b.purpose,b.status,b.created_at,i.id AS instrument_id,i.name AS instrument_name,i.asset_code,
                   u.display_name,s.starts_at,s.ends_at,rev.note AS review_note,ur.started_at AS used_from,ur.ended_at AS used_to
            FROM dbo.Booking b JOIN dbo.OpenSlot s ON s.id=b.slot_id JOIN dbo.Instrument i ON i.id=s.instrument_id
            JOIN dbo.AppUser u ON u.id=b.user_id LEFT JOIN dbo.BookingReview rev ON rev.booking_id=b.id
            LEFT JOIN dbo.UsageRecord ur ON ur.booking_id=b.id
            """+f+"ORDER BY b.id DESC",f.args.toArray());
    }
    static void userReview(Server.Request r) throws Exception {
        int id=r.id("id");
        String status=oneOf(r.p("status"),"ACTIVE","REJECTED"), role=oneOf(r.p("role"),"USER","MANAGER","ADMIN","AUDITOR");
        if(id==r.userId && (!status.equals("ACTIVE") || !role.equals("ADMIN"))) throw new Server.Problem(409,"不能撤销自己的管理员权限");
        Server.transaction(r.db,()->{
            Server.exec(r.db,"DECLARE @rc int; EXEC @rc=sys.sp_getapplock @Resource=N'LabBooking/user-review',@LockMode='Exclusive',@LockOwner='Transaction',@LockTimeout=5000; IF @rc<0 THROW 50201,N'账号正在审核，请重试。',1;");
            var actor=Server.rows(r.db,"SELECT u.id FROM dbo.AppUser u JOIN dbo.UserRole ur ON u.id=ur.user_id JOIN dbo.AppRole a ON a.id=ur.role_id WHERE u.id=? AND u.status='ACTIVE' AND a.code='ADMIN'",r.userId);
            if(actor.isEmpty()) throw new Server.Problem(403,"管理员权限已变更");
            if(Server.update(r.db,"UPDATE dbo.AppUser SET status=? WHERE id=?",status,id)!=1) throw new Server.Problem(404,"用户不存在");
            Server.update(r.db,"DELETE FROM dbo.UserRole WHERE user_id=?",id);
            Server.update(r.db,"INSERT dbo.UserRole(user_id,role_id) SELECT ?,id FROM dbo.AppRole WHERE code=?",id,role);
            Server.update(r.db,"INSERT dbo.AuditLog(actor_id,action,target,detail) VALUES(?,N'USER_ROLE',?,?)",r.userId,"user/"+id,status+" "+role);
            return null;
        });
    }

    enum DataSet {
        CAMPUS("Campus","name"), LAB("Lab","campus_id","name"), CATEGORY("Category","name"),
        MODEL("InstrumentModel","category_id","brand","model_name"), INSTRUMENT("Instrument","model_id","lab_id","asset_code","name","description"),
        SLOT("OpenSlot","instrument_id","starts_at","ends_at");
        final String table;
        final List<String> cols;
        DataSet(String table,String... cols){this.table="dbo."+table; this.cols=List.of(cols);}
        static DataSet of(String kind){
            try {return valueOf(kind.toUpperCase(Locale.ROOT));} catch(IllegalArgumentException ex){throw new Server.Problem(400,"未知的数据表");}
        }
    }
    static List<Map<String,Object>> dataset(Server.Request r) throws SQLException {
        DataSet data=DataSet.of(r.p("kind")); Filter f=new Filter();
        if(r.role.equals("MANAGER")) {
            if(data==DataSet.INSTRUMENT) f.add("lab_id=?",r.labId);
            if(data==DataSet.SLOT) f.add("instrument_id IN(SELECT id FROM dbo.Instrument WHERE lab_id=?)",r.labId);
        }
        return Server.rows(r.db,"SELECT id,"+String.join(",",data.cols)+" FROM "+data.table+f+" ORDER BY id",f.args.toArray());
    }
    static int mutate(Server.Request r,boolean deleting) throws Exception {
        DataSet data=DataSet.of(r.p("kind"));
        int id=deleting || !r.p("id").isBlank()?r.id("id"):0;
        if(r.role.equals("MANAGER") && data!=DataSet.INSTRUMENT && data!=DataSet.SLOT) throw new Server.Problem(403,"基础字典由系统管理员维护");
        return Server.transaction(r.db,()->{
            Map<String,Object> existing=Map.of();
            if(id>0) {
                var rows=Server.rows(r.db,"SELECT * FROM "+data.table+" WITH(UPDLOCK,HOLDLOCK) WHERE id=?",id);
                if(rows.isEmpty()) throw new Server.Problem(404,"记录不存在"); existing=rows.get(0);
            }
            if(data==DataSet.INSTRUMENT && r.role.equals("MANAGER")) {
                if(id>0 && !existing.get("lab_id").equals(r.labId) || !deleting && r.id("lab_id")!=r.labId) throw new Server.Problem(403,"只可维护本实验室的仪器");
            }
            if(data==DataSet.SLOT){
                SortedSet<Integer> instruments=new TreeSet<>();
                if(id>0) instruments.add((int)existing.get("instrument_id"));
                if(!deleting) instruments.add(r.id("instrument_id"));
                for(int instrument:instruments){
                    if(r.role.equals("MANAGER") && Server.rows(r.db,"SELECT id FROM dbo.Instrument WITH(UPDLOCK,HOLDLOCK) WHERE id=? AND lab_id=?",instrument,r.labId).isEmpty())
                        throw new Server.Problem(403,"只可维护本实验室的时段");
                    Server.exec(r.db,"EXEC dbo.LockInstrument ?",instrument);
                }
            }
            if(deleting){Server.update(r.db,"DELETE FROM "+data.table+" WHERE id=?",id); return id;}
            List<Object> args=new ArrayList<>();
            for(String col:data.cols) {
                if(col.endsWith("_id")) args.add(r.id(col));
                else if(col.endsWith("_at")) args.add(timestamp(r,col));
                else if(col.equals("description")) {if(r.p(col).length()>1000) throw new Server.Problem(400,"介绍最多 1000 字"); args.add(r.p(col));}
                else args.add(r.required(col,160));
            }
            if(id>0) {
                String sets=String.join(",",data.cols.stream().map(col->col+"=?").toList()); args.add(id);
                Server.update(r.db,"UPDATE "+data.table+" SET "+sets+" WHERE id=?",args.toArray()); return id;
            }
            String marks=String.join(",",Collections.nCopies(args.size(),"?"));
            var result=Server.rows(r.db,"SET NOCOUNT ON; INSERT "+data.table+"("+String.join(",",data.cols)+") VALUES("+marks+"); SELECT CAST(SCOPE_IDENTITY() AS int) id;",args.toArray());
            return (int)result.get(0).get("id");
        });
    }
    static Map<String,Object> audit(Server.Request r) throws SQLException {
        String from="""
            FROM (SELECT a.*,u.username,CASE WHEN LEFT(a.detail,8)='[DENIED]' THEN 'DENIED' WHEN LEFT(a.detail,7)='[ERROR]' THEN 'ERROR' ELSE 'OK' END result
                  FROM dbo.AuditLog a LEFT JOIN dbo.AppUser u ON u.id=a.actor_id) q
            """;
        Filter f=new Filter();
        if(!r.p("actor").isBlank()) f.add("q.username LIKE ?","%"+like(r.p("actor"))+"%");
        if(!r.p("action").isBlank()) f.add("q.action LIKE ?","%"+like(r.p("action"))+"%");
        if(!r.p("result").isBlank()) f.add("q.result=?",oneOf(r.p("result"),"OK","ERROR","DENIED"));
        if(!r.p("from").isBlank()) f.add("q.occurred_at>=?",LocalDate.parse(r.p("from")).toString());
        if(!r.p("to").isBlank()) f.add("q.occurred_at<?",LocalDate.parse(r.p("to")).plusDays(1).toString());
        var out=new LinkedHashMap<>(page(r,"SELECT q.*",from,f,"q.id DESC"));
        out.put("summary",Server.rows(r.db,"SELECT action,result,COUNT_BIG(*) count "+from+f+" GROUP BY action,result ORDER BY COUNT_BIG(*) DESC,action",f.args.toArray()));
        return out;
    }
}
