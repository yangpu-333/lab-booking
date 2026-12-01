import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.*;
import javax.swing.text.html.parser.ParserDelegator;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLOutputFactory;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

final class Exchange {
    static final String SOURCE = "https://www.htu.edu.cn/fxcs/_t4743/2025/1218/c23226a366699/page.htm";
    record Entry(String name, String brand, String model) {
        String key() throws Exception {
            String canonical = String.join("\u001f", name, brand, model).toLowerCase(Locale.ROOT);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        }
    }
    static String clean(String s) { return s == null ? "" : s.replace('\u00a0',' ').replaceAll("\\s+", " ").strip(); }
    static Server.Problem invalid(String s) { return new Server.Problem(400, s); }
    static int positive(String s) {
        try { int n=Integer.parseInt(s); if(n>0) return n; } catch(NumberFormatException ignored) {}
        throw invalid("请选择有效的目录、实验室和仪器类别");
    }
    static boolean handle(Server.Request r) throws Exception {
        switch(r.action) {
            case "sync-catalog" -> {
                r.post(); r.require("ADMIN");
                boolean live = "live".equals(r.p("mode"));
                if(!live && !"snapshot".equals(r.p("mode"))) throw invalid("请选择在线或样本采集");
                r.json(store(r.db, readCatalog(live), SOURCE));
            }
            case "import-xml" -> { r.post(); r.require("ADMIN"); r.json(store(r.db, xml(r.p("xml")), "XML")); }
            case "review-candidate" -> { r.post(); r.require("ADMIN"); publish(r); r.json(true); }
            case "candidates" -> { read(r,"ADMIN"); r.json(Server.rows(r.db,"SELECT id,name,brand,model_name,status,source_url,published_instrument_id FROM dbo.CatalogCandidate ORDER BY id DESC")); }
            case "export-xml" -> {
                read(r,"USER","ADMIN","MANAGER","AUDITOR"); r.file(exportXml(r.db),"application/xml; charset=utf-8","instrument-catalog.xml");
            }
            case "report-word" -> {
                read(r,"USER","ADMIN","MANAGER","AUDITOR");
                r.file(word(r),"application/vnd.openxmlformats-officedocument.wordprocessingml.document","instrument-report.docx");
            }
            default -> { return false; }
        }
        return true;
    }
    static void read(Server.Request r,String... roles) {
        if(!r.method.equals("GET")) throw new Server.Problem(405,"请使用 GET");
        r.require(roles);
    }
    static List<Entry> readCatalog(boolean live) throws Exception {
        String html;
        if(live) {
            try {
                var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
                var request=HttpRequest.newBuilder(URI.create(SOURCE)).timeout(Duration.ofSeconds(15)).GET().build();
                var response=client.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if(response.statusCode()!=200 || response.body().length()>2_000_000) throw new IOException("网页响应异常");
                html=response.body();
            } catch(IOException e) { throw new Server.Problem(502,"公开目录暂不可用，可重试或使用离线样本"); }
        } else html=Files.readString(Path.of("data/catalog-sample.html"));
        List<Entry> items=new ArrayList<>();
        new ParserDelegator().parse(new StringReader(html),new HTMLEditorKit.ParserCallback(){
            final List<String> cells=new ArrayList<>();
            StringBuilder cell;
            boolean header;
            public void handleStartTag(HTML.Tag tag,MutableAttributeSet a,int p){
                if(tag==HTML.Tag.TR) cells.clear();
                if(tag==HTML.Tag.TD || tag==HTML.Tag.TH) cell=new StringBuilder();
            }
            public void handleText(char[] chars,int p){ if(cell!=null) cell.append(chars); }
            public void handleEndTag(HTML.Tag tag,int p){
                if((tag==HTML.Tag.TD || tag==HTML.Tag.TH) && cell!=null){ cells.add(clean(cell.toString())); cell=null; }
                if(tag==HTML.Tag.TR && cells.size()==4){
                    if(cells.get(1).equals("仪器名称") && cells.get(2).equals("型号")) header=true;
                    else if(header && cells.get(0).matches("[0-9]+")) items.add(new Entry(cells.get(1),cells.get(3),cells.get(2)));
                }
                if(tag==HTML.Tag.TABLE) header=false;
            }
        },true);
        if(items.isEmpty()) throw new Server.Problem(422,"未识别到仪器表头及数据行，请检查数据源");
        return items;
    }
    static List<Entry> xml(String value) throws Exception {
        if(value==null || value.length()>500_000) throw invalid("XML 超出大小限制");
        var factory=DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");
        factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        Element root;
        try { root=factory.newDocumentBuilder().parse(new InputSource(new StringReader(value))).getDocumentElement(); }
        catch(org.xml.sax.SAXException e){ throw invalid("XML 解析失败，请使用目录导出的格式"); }
        if(!root.getTagName().equals("catalog")) throw invalid("根元素应为 catalog");
        List<Entry> all=new ArrayList<>();
        for(Node node=root.getFirstChild(); node!=null; node=node.getNextSibling()){
            if(!(node instanceof Element row)) continue;
            if(!row.getTagName().equals("instrument")) throw invalid("目录中仅支持 instrument 元素");
            all.add(new Entry(field(row,"name"),field(row,"brand"),field(row,"model")));
        }
        if(all.isEmpty() || all.size()>1000) throw invalid("每次应导入 1 至 1000 条型号记录");
        return all;
    }
    static String field(Element e,String name){
        var nodes=e.getElementsByTagName(name);
        if(nodes.getLength()!=1) throw invalid("XML 字段缺失或重复 "+name);
        return clean(nodes.item(0).getTextContent());
    }
    interface Work<T> { T run() throws Exception; }
    static <T> T transaction(Connection c,Work<T> body) throws Exception {
        c.setAutoCommit(false);
        try { T result=body.run(); c.commit(); return result; }
        catch(Exception e){ c.rollback(); throw e; }
        finally { c.setAutoCommit(true); }
    }
    static Map<String,Integer> store(Connection db,List<Entry> items,String source) throws Exception {
        return transaction(db,()->{
            int added=0;
            for(Entry e:items){
                if(e.name.isBlank() || e.brand.isBlank() || e.model.isBlank() || e.name.length()>160 || e.brand.length()>100 || e.model.length()>160)
                    throw invalid("仪器名称、厂家或型号为空或过长，已撤销整批导入");
                String key=e.key();
                added+=Server.update(db,"""
                    INSERT dbo.CatalogCandidate(source_url,source_key,name,brand,model_name,status)
                    SELECT ?,?,?,?,?,'PENDING'
                    WHERE NOT EXISTS (SELECT 1 FROM dbo.CatalogCandidate WITH(UPDLOCK,HOLDLOCK) WHERE source_key=?)
                    AND NOT EXISTS (SELECT 1 FROM dbo.Instrument i JOIN dbo.InstrumentModel m ON m.id=i.model_id
                                    WHERE i.name=? AND m.brand=? AND m.model_name=?)
                    """,source,key,e.name,e.brand,e.model,key,e.name,e.brand,e.model);
            }
            return Map.of("added",added,"skipped",items.size()-added);
        });
    }
    static void publish(Server.Request r) throws Exception {
        int id=positive(r.p("id"));
        String decision=r.p("decision");
        if(!Set.of("APPROVED","REJECTED").contains(decision)) throw invalid("无效的审核决定");
        transaction(r.db,()->{
            var rows=Server.rows(r.db,"SELECT * FROM dbo.CatalogCandidate WITH(UPDLOCK,HOLDLOCK) WHERE id=?",id);
            if(rows.isEmpty()) throw new Server.Problem(404,"候选记录不存在");
            var row=rows.get(0);
            if(!"PENDING".equals(row.get("status"))) throw new Server.Problem(409,"候选记录已经审核");
            Object published=null;
            if("APPROVED".equals(decision)){
                int category=positive(r.p("categoryId")), lab=positive(r.p("labId"));
                var models=Server.rows(r.db,"SELECT id,category_id FROM dbo.InstrumentModel WITH(UPDLOCK,HOLDLOCK) WHERE brand=? AND model_name=?",row.get("brand"),row.get("model_name"));
                Object modelId;
                if(models.isEmpty()) modelId=Server.rows(r.db,"INSERT dbo.InstrumentModel(category_id,brand,model_name) OUTPUT inserted.id VALUES(?,?,?)",category,row.get("brand"),row.get("model_name")).get(0).get("id");
                else {
                    if(((Number)models.get(0).get("category_id")).intValue()!=category) throw invalid("已有型号属于其他类别，请选择其原类别");
                    modelId=models.get(0).get("id");
                }
                published=Server.rows(r.db,"INSERT dbo.Instrument(model_id,lab_id,asset_code,name,description) OUTPUT inserted.id VALUES(?,?,?,?,?)",modelId,lab,"CAT-"+id,row.get("name"),"目录审核发布").get(0).get("id");
            }
            Server.update(r.db,"UPDATE dbo.CatalogCandidate SET status=?,reviewer_id=?,reviewed_at=SYSDATETIME(),published_instrument_id=? WHERE id=?",decision,r.userId,published,id);
            return true;
        });
    }
    static byte[] exportXml(Connection c) throws Exception {
        var out=new ByteArrayOutputStream();
        var w=XMLOutputFactory.newFactory().createXMLStreamWriter(out,"UTF-8");
        w.writeStartDocument("UTF-8","1.0"); w.writeStartElement("catalog"); w.writeAttribute("version","1");
        for(var row:Server.rows(c,"SELECT DISTINCT i.name,m.brand,m.model_name AS model FROM dbo.Instrument i JOIN dbo.InstrumentModel m ON m.id=i.model_id ORDER BY i.name,m.brand,m.model_name")){
            w.writeStartElement("instrument");
            for(String k:List.of("name","brand","model")){ w.writeStartElement(k); w.writeCharacters(row.get(k).toString()); w.writeEndElement(); }
            w.writeEndElement();
        }
        w.writeEndElement(); w.writeEndDocument(); w.close(); return out.toByteArray();
    }
    static String esc(Object v){
        return Objects.toString(v,"").replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");
    }
    static void addStats(StringBuilder out,String title,List<?> rows){
        out.append("<h2>").append(title).append("</h2><table><tr>");
        for(String h:List.of("名称","预约数","批准数","通过率（%）","实际机时（分钟）","维修（分钟）")) out.append("<th>").append(h).append("</th>");
        out.append("</tr>");
        for(Object obj:rows){
            Map<?,?> row=(Map<?,?>)obj; out.append("<tr>");
            for(String k:List.of("name","booking_count","approved_count","approval_rate","usage_minutes","maintenance_minutes")) out.append("<td>").append(esc(row.get(k))).append("</td>");
            out.append("</tr>");
        }
        out.append("</table>");
    }
    static byte[] word(Server.Request r) throws Exception {
        Map<String,Object> stats=Server.stats(r);
        StringBuilder html=new StringBuilder("<meta charset='utf-8'><h1>仪器预约与使用统计</h1><p>");
        html.append("统计期间　").append(esc(r.p("from"))).append(" 至 ").append(esc(r.p("to"))).append("（空白表示不限）</p>");
        Map<String,Object> total=new LinkedHashMap<>(); ((Map<?,?>)stats.get("summary")).forEach((k,v)->total.put(k.toString(),v)); total.put("name","当前筛选合计");
        addStats(html,"当前范围",List.of(total)); addStats(html,"按位置",(List<?>)stats.get("groups"));
        addStats(html,"按月份",(List<?>)stats.get("months")); addStats(html,"按类别",(List<?>)stats.get("categories"));
        var dir=Files.createTempDirectory("lab-report-");
        Path source=dir.resolve("report.html"), output=dir.resolve("report.docx");
        try{
            Files.writeString(source,html); var proc=new ProcessBuilder("pandoc",source.toString(),"-o",output.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if(!proc.waitFor(25,TimeUnit.SECONDS)){ proc.destroyForcibly().waitFor(); throw new IOException("报表生成超时"); }
            if(proc.exitValue()!=0) throw new IOException("Word 报表生成失败");
            return Files.readAllBytes(output);
        } finally { Files.deleteIfExists(source); Files.deleteIfExists(output); Files.deleteIfExists(dir); }
    }
    static void schedule(){
        var timer=Executors.newSingleThreadScheduledExecutor(x->{Thread t=new Thread(x,"catalog-sync"); t.setDaemon(true); return t;});
        timer.scheduleWithFixedDelay(()->{
            try(var c=Server.connect()){
                var counts=store(c,readCatalog(true),SOURCE);
                Server.update(c,"INSERT dbo.AuditLog(action,target,detail) VALUES('AUTO_SYNC','catalog',?)",counts.toString());
            } catch(Exception e){System.err.println("定时目录同步失败 "+e.getMessage());}
        },24,24,TimeUnit.HOURS);
    }
}
