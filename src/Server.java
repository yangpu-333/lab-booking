import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.SecureRandom;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public final class Server {
    static final SecureRandom RANDOM = new SecureRandom();
    static final int ROUNDS = 210000;
    static final long SESSION_SECONDS = 4 * 3600;
    static final Map<String,Session> sessions = new ConcurrentHashMap<>();
    static final Set<String> PUBLIC_ACTIONS = Set.of("session","options","login","register");
    record Session(int id, Instant expires) {}

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("LAB_PORT","8765"));
        try (Connection c = connect()) { rows(c, "SELECT TOP(0) id FROM dbo.AppUser"); }
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1",port),32);
        http.createContext("/api/",Server::api);
        http.createContext("/",Server::serveFile);
        http.setExecutor(Executors.newFixedThreadPool(8));
        http.start();
        Exchange.schedule();
        System.out.println("LabBooking http://127.0.0.1:" + port + "/");
    }

    static Connection connect() throws SQLException {
        Connection c=DriverManager.getConnection(System.getenv().getOrDefault("LAB_JDBC_URL",
            "jdbc:sqlserver://127.0.0.1:1433;databaseName=LabBookingCourse;integratedSecurity=true;encrypt=true;trustServerCertificate=true;loginTimeout=6"));
        try { exec(c,"EXECUTE AS USER='lab_web'"); return c; }
        catch(SQLException ex) { c.close(); throw ex; }
    }
    static final class Problem extends RuntimeException {
        final int status;
        Problem(int status,String message) { super(message); this.status=status; }
    }
    static final class Request {
        final HttpExchange exchange;
        final Connection db;
        final String method,action;
        final Map<String,String> params = new HashMap<>();
        String role="", sessionKey="";
        int userId, labId;
        Map<String,Object> user;
        boolean sent;
        Request(HttpExchange e,Connection c) throws Exception {
            exchange=e; db=c; method=e.getRequestMethod(); action=e.getRequestURI().getPath().substring(5);
            parse(e.getRequestURI().getRawQuery());
            if ("POST".equals(method)) {
                String host=e.getRequestHeaders().getFirst("Host");
                String origin=e.getRequestHeaders().getFirst("Origin");
                String fetch=e.getRequestHeaders().getFirst("Sec-Fetch-Site");
                if ("cross-site".equals(fetch) || origin!=null && !origin.equals("http://"+host))
                    throw new Problem(403,"跨站请求被拒绝");
                String type=e.getRequestHeaders().getFirst("Content-Type");
                if (type==null || type.split(";")[0].strip().equalsIgnoreCase("application/x-www-form-urlencoded")) {
                    byte[] bytes=e.getRequestBody().readNBytes(2_100_001);
                    if(bytes.length>2_100_000) throw new Problem(413,"表单超过大小限制");
                    parse(new String(bytes,StandardCharsets.UTF_8));
                } else throw new Problem(415,"请使用表单提交");
            } else if (!"GET".equals(method)) throw new Problem(405,"请使用 GET 或 POST");
            String cookie=e.getRequestHeaders().getFirst("Cookie");
            if (cookie!=null) for(String field:cookie.split(";")) {
                String pair=field.strip();
                if(pair.startsWith("LabSession=")) sessionKey=pair.substring(11);
            }
            Session session=sessions.get(sessionKey);
            if(session!=null && session.expires.isAfter(Instant.now())) loadUser(session.id);
            else if(session!=null) sessions.remove(sessionKey);
        }
        void parse(String raw) {
            if(raw==null || raw.isEmpty()) return;
            for(String item:raw.split("&")) {
                String[] kv=item.split("=",2);
                params.put(URLDecoder.decode(kv[0],StandardCharsets.UTF_8),
                    kv.length==2?URLDecoder.decode(kv[1],StandardCharsets.UTF_8):"");
            }
        }
        void loadUser(int id) throws SQLException {
            var found=rows(db,"SELECT u.id,u.username,u.display_name,u.lab_id,r.code AS role FROM dbo.AppUser u JOIN dbo.UserRole ur ON ur.user_id=u.id JOIN dbo.AppRole r ON r.id=ur.role_id WHERE u.status='ACTIVE' AND u.id=?",id);
            if(found.isEmpty()) return;
            user=found.get(0); userId=id; role=(String)user.get("role");
            if(user.get("lab_id") instanceof Number n) labId=n.intValue();
            exec(db,"EXEC sys.sp_set_session_context @key=N'actor_id',@value=?",id);
        }
        String p(String key) { return params.getOrDefault(key,""); }
        String required(String key,int max) {
            String value=p(key).strip();
            if(value.isEmpty() || value.length()>max) throw new Problem(400,"请检查字段 "+key+" 的长度（1–"+max+"）");
            return value;
        }
        int id(String key) { return integer(p(key),key,1,Integer.MAX_VALUE); }
        int opt(String key,int fallback,int max) { return p(key).isBlank()?fallback:integer(p(key),key,1,max); }
        void post() { if(!method.equals("POST")) throw new Problem(405,"请用 POST 提交"); }
        void get() { if(!method.equals("GET")) throw new Problem(405,"请用 GET 查询"); }
        void require(String... roles) {
            if(userId==0) throw new Problem(401,"请先登录");
            if(roles.length>0 && !Arrays.asList(roles).contains(role)) throw new Problem(403,"当前角色没有该权限");
        }
        void json(Object data) throws IOException {
            Map<String,Object> payload=new LinkedHashMap<>(); payload.put("ok",true); payload.put("data",data);
            sent=true; send(exchange,200,"application/json; charset=utf-8",encode(payload).getBytes(StandardCharsets.UTF_8));
        }
        void file(byte[] data,String mime,String filename) throws IOException {
            exchange.getResponseHeaders().set("Content-Disposition","attachment; filename*=UTF-8''"+URLEncoder.encode(filename,StandardCharsets.UTF_8).replace("+","%20"));
            sent=true; send(exchange,200,mime,data);
        }
    }
    static int integer(String value,String label,int min,int max) {
        try { int n=Integer.parseInt(value); if(n>=min && n<=max) return n; } catch(NumberFormatException ignored){}
        throw new Problem(400,"无效数值 "+label);
    }
    static void api(HttpExchange e) throws IOException {
        Request r=null;
        try(Connection c=connect()) {
            try {
                verifyHost(e);
                r=new Request(e,c);
                if(!PUBLIC_ACTIONS.contains(r.action)) r.require();
                switch(r.action) {
                    case "session" -> {r.get(); r.json(r.user);}
                    case "login" -> login(r);
                    case "logout" -> {r.post(); sessions.remove(r.sessionKey); cookie(r,"",0); r.json(true);}
                    case "register" -> register(r);
                    case "stats" -> {r.get(); r.json(stats(r));}
                    default -> { if(!Domain.handle(r) && !Exchange.handle(r)) throw new Problem(404,"接口不存在"); }
                }
                log(c,r,"OK","");
            } catch(Exception ex) {
                int status=status(ex);
                String message=safeMessage(ex,status);
                if(r!=null) log(c,r,status==403||status==401?"DENIED":"ERROR",message);
                if(r==null || !r.sent) error(e,status,message);
            }
        } catch(SQLException ex) { error(e,503,"数据库连接失败，请检查本机 SQL Server"); }
        finally { e.close(); }
    }
    static int status(Exception ex) {
        if(ex instanceof Problem p) return p.status;
        if(ex instanceof IllegalArgumentException || ex instanceof java.time.DateTimeException) return 400;
        if(ex instanceof SQLException s) {
            if(s.getErrorCode()==229) return 403;
            if(s.getErrorCode()>=50000 || Set.of(547,2601,2627,2628,515,241,242,8152,1205).contains(s.getErrorCode())) return 409;
        }
        return 500;
    }
    static String safeMessage(Exception ex,int status) {
        if(ex instanceof Problem || ex instanceof SQLException s && s.getErrorCode()>=50000) return ex.getMessage();
        if(status==409) return "提交与已有记录或数据库约束冲突，请刷新后检查";
        if(status==400) return "参数或日期格式无效";
        if(status==403) return "数据库权限不足";
        System.err.println(ex.getClass().getSimpleName()+": "+ex.getMessage());
        return "服务处理失败，请查看服务端日志";
    }
    static void log(Connection c,Request r,String result,String detail) {
        try {
            String target=r.action;
            for(String key:List.of("booking_id","maintenance_id","slot_id","id","instrument_id"))
                if(r.p(key).matches("[0-9]{1,10}")) { target+=" "+key+"="+r.p(key); break; }
            String text="["+result+"] "+detail;
            update(c,"INSERT dbo.AuditLog(actor_id,action,target,detail) VALUES(?,?,?,?)",
                r.userId==0?null:r.userId, ("HTTP_"+r.method+"_"+r.action).substring(0,Math.min(48,6+r.method.length()+r.action.length())),
                target.substring(0,Math.min(100,target.length())),text.substring(0,Math.min(240,text.length())));
        } catch(SQLException ex) { System.err.println("审计写入失败 "+ex.getErrorCode()); }
    }
    static void verifyHost(HttpExchange e) {
        String host=e.getRequestHeaders().getFirst("Host");
        if(host==null || !host.toLowerCase(Locale.ROOT).matches("(127\\.0\\.0\\.1|localhost)(:[0-9]+)?"))
            throw new Problem(403,"请通过本机地址访问");
    }
    static void cookie(Request r,String token,long seconds) {
        r.exchange.getResponseHeaders().add("Set-Cookie","LabSession="+token+"; Path=/; HttpOnly; SameSite=Strict; Max-Age="+seconds);
    }
    static void login(Request r) throws Exception {
        r.post();
        String name=r.required("username",64);
        var found=rows(r.db,"SELECT id,password_hash,status FROM dbo.AppUser WHERE username=?",name);
        if(found.isEmpty() || !checkPassword(r.p("password"),String.valueOf(found.get(0).get("password_hash"))))
            throw new Problem(401,"用户名或密码错误");
        int id=((Number)found.get(0).get("id")).intValue();
        if(!"ACTIVE".equals(found.get(0).get("status"))) throw new Problem(403,"账号尚未获批或已停用");
        r.loadUser(id);
        if(r.user==null) throw new Problem(403,"账号尚未分配角色");
        sessions.remove(r.sessionKey); sessions.entrySet().removeIf(e->e.getValue().expires.isBefore(Instant.now()));
        byte[] nonce=new byte[32]; RANDOM.nextBytes(nonce);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        sessions.put(token,new Session(id,Instant.now().plusSeconds(SESSION_SECONDS))); cookie(r,token,SESSION_SECONDS);
        r.json(r.user);
    }
    static void register(Request r) throws Exception {
        r.post();
        String name=r.required("username",48), display=r.required("display_name",60), pass=r.p("password");
        if(!name.matches("[A-Za-z0-9_.-]{3,48}")) throw new Problem(400,"用户名须为 3–48 位字母、数字、点、下划线或短横线");
        if(pass.length()<8 || pass.length()>128) throw new Problem(400,"密码长度应为 8–128 位");
        int lab=r.id("lab_id");
        update(r.db,"INSERT dbo.AppUser(username,password_hash,display_name,lab_id,status) VALUES(?,?,?,?,'PENDING')",name,hashPassword(pass),display,lab);
        r.json(true);
    }
    static byte[] derive(String password,byte[] salt,int rounds) throws Exception {
        PBEKeySpec spec=new PBEKeySpec(password.toCharArray(),salt,rounds,256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); }
    }
    static boolean checkPassword(String p,String hash) throws Exception {
        if(p.length()>128) return false;
        String[] fields=hash.split("\\$",-1);
        if(fields.length!=3) return false;
        return MessageDigest.isEqual(derive(p,Base64.getDecoder().decode(fields[1]),Integer.parseInt(fields[0])), Base64.getDecoder().decode(fields[2]));
    }
    static String hashPassword(String p) throws Exception {
        byte[] salt=new byte[16]; RANDOM.nextBytes(salt);
        return ROUNDS+"$"+Base64.getEncoder().encodeToString(salt)+"$"+Base64.getEncoder().encodeToString(derive(p,salt,ROUNDS));
    }
    static List<Map<String,Object>> rows(Connection db,String sql,Object... args) throws SQLException {
        try(PreparedStatement ps=db.prepareStatement(sql)) {
            bind(ps,args);
            boolean results=ps.execute();
            while(!results && ps.getUpdateCount()!=-1) results=ps.getMoreResults();
            if(!results) return List.of();
            try(ResultSet rs=ps.getResultSet()) {
                List<Map<String,Object>> all=new ArrayList<>();
                var meta=rs.getMetaData();
                while(rs.next()) {
                    Map<String,Object> row=new LinkedHashMap<>();
                    for(int i=1;i<=meta.getColumnCount();i++) {
                        Object val=rs.getObject(i);
                        if(val instanceof Timestamp ts) val=ts.toLocalDateTime().toString();
                        row.put(meta.getColumnLabel(i),val);
                    }
                    all.add(row);
                }
                return all;
            }
        }
    }
    static int update(Connection c,String sql,Object... args) throws SQLException {
        try(PreparedStatement ps=c.prepareStatement(sql)){bind(ps,args); return ps.executeUpdate();}
    }
    static void bind(PreparedStatement ps,Object[] args) throws SQLException {
        for(int i=0;i<args.length;i++) ps.setObject(i+1,args[i]);
    }
    static void exec(Connection c,String sql,Object... args) throws SQLException {
        try(PreparedStatement ps=c.prepareStatement(sql)) {
            bind(ps,args);
            boolean hasRows=ps.execute();
            while(hasRows || ps.getUpdateCount()!=-1) hasRows=ps.getMoreResults();
        }
    }
    interface Work<T> {T run() throws Exception;}
    static <T> T transaction(Connection c,Work<T> work) throws Exception {
        c.setAutoCommit(false);
        try {
            // The JDBC driver starts an implicit SQL Server transaction on the
            // first table read. A transaction-owned application lock needs it.
            rows(c,"SELECT TOP(1) id FROM dbo.AppRole ORDER BY id");
            T out=work.run(); c.commit(); return out;
        }
        catch(Exception ex){c.rollback(); throw ex;}
        finally {c.setAutoCommit(true);}
    }
    static Map<String,Object> stats(Request r) throws SQLException { return Reports.stats(r); }
    static void serveFile(HttpExchange e) throws IOException {
        try {
            verifyHost(e);
            if(!e.getRequestMethod().equals("GET")) throw new Problem(405,"只支持 GET");
            Path root=Path.of("web").toAbsolutePath().normalize();
            String path=e.getRequestURI().getPath();
            Path target=root.resolve(path.equals("/")?"index.html":path.substring(1)).normalize();
            if(!target.startsWith(root) || !Files.isRegularFile(target) || !target.toRealPath().startsWith(root.toRealPath())) throw new Problem(404,"文件不存在");
            String name=target.getFileName().toString();
            String type=name.endsWith(".js")?"text/javascript; charset=utf-8":name.endsWith(".css")?"text/css; charset=utf-8":Files.probeContentType(target);
            send(e,200,type==null?"application/octet-stream":type,Files.readAllBytes(target));
        } catch(Problem ex){error(e,ex.status,ex.getMessage());} finally{e.close();}
    }
    static void send(HttpExchange e,int code,String type,byte[] bytes) throws IOException {
        e.getResponseHeaders().set("Content-Type",type); e.getResponseHeaders().set("X-Content-Type-Options","nosniff"); e.getResponseHeaders().set("Cache-Control","no-store");
        e.sendResponseHeaders(code,bytes.length); e.getResponseBody().write(bytes);
    }
    static void error(HttpExchange e,int status,String message) throws IOException {
        send(e,status,"application/json; charset=utf-8",encode(Map.of("ok",false,"error",message)).getBytes(StandardCharsets.UTF_8));
    }
    static String encode(Object v) {
        if(v==null) return "null";
        if(v instanceof Number || v instanceof Boolean) return v.toString();
        if(v instanceof Map<?,?> map) {var j=new StringJoiner(",","{","}"); map.forEach((k,val)->j.add(encode(k.toString())+":"+encode(val))); return j.toString();}
        if(v instanceof Iterable<?> list){var j=new StringJoiner(",","[","]"); for(Object obj:list) j.add(encode(obj)); return j.toString();}
        String s=v.toString(); var b=new StringBuilder("\"");
        for(char c:s.toCharArray()) switch(c){
            case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
            default -> {if(c<32) b.append(String.format("\\u%04x",(int)c)); else b.append(c);}
        }
        return b.append('"').toString();
    }
}
