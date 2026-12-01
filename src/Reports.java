import java.sql.SQLException;
import java.time.*;
import java.util.*;

final class Reports {
    private static final class Metrics {
        int bookings, approved, reviewed;
        long useSeconds, maintenanceSeconds;
        void add(Metrics m){bookings+=m.bookings; approved+=m.approved; reviewed+=m.reviewed; useSeconds+=m.useSeconds; maintenanceSeconds+=m.maintenanceSeconds;}
        Map<String,Object> data() {
            Map<String,Object> result=new LinkedHashMap<>();
            result.put("booking_count",bookings); result.put("approved_count",approved); result.put("reviewed_count",reviewed);
            result.put("approval_rate",reviewed==0?0.0:Math.round(1000.0*approved/reviewed)/10.0);
            result.put("usage_minutes",useSeconds/60); result.put("maintenance_minutes",maintenanceSeconds/60);
            return result;
        }
    }
    record Label(int id,String name) {}
    private static List<Map<String,Object>> breakdown(Map<Label,Metrics> grouped) {
        List<Map<String,Object>> result=new ArrayList<>();
        for(var entry:grouped.entrySet()){
            var row=entry.getValue().data(); row.put("id",entry.getKey().id()); row.put("name",entry.getKey().name()); result.add(row);
        }
        return result;
    }
    static Map<String,Object> stats(Server.Request r) throws SQLException {
        r.require();
        Domain.Filter f=new Domain.Filter();
        f.id(r,"c.id","campus_id"); f.id(r,"l.id","lab_id"); f.id(r,"i.id","instrument_id"); f.id(r,"k.id","category_id");
        LocalDateTime from=(r.p("from").isBlank()?LocalDate.of(1,1,1):LocalDate.parse(r.p("from"))).atStartOfDay();
        LocalDateTime until=(r.p("to").isBlank()?LocalDate.of(9999,12,31):LocalDate.parse(r.p("to")).plusDays(1)).atStartOfDay();
        if(!from.isBefore(until) || from.getYear()<1 || until.getYear()>9999) throw new Server.Problem(400,"请选择有效的起止日期");

        var instruments=Server.rows(r.db,"SELECT "+Domain.CATALOG_FIELDS+Domain.CATALOG_FROM+f+" ORDER BY c.name,l.name,i.name,i.id",f.args.toArray());
        Map<Integer,Metrics> perInstrument=new HashMap<>();
        for(var row:instruments) perInstrument.put((int)row.get("id"),new Metrics());
        String sql="""
            WITH selected AS (SELECT i.id
            """+Domain.CATALOG_FROM+f+"""
            ), events AS (
                SELECT s.instrument_id,'B' kind,s.starts_at s,s.starts_at e,rev.decision FROM selected i
                JOIN dbo.OpenSlot s ON s.instrument_id=i.id JOIN dbo.Booking b ON b.slot_id=s.id
                LEFT JOIN dbo.BookingReview rev ON rev.booking_id=b.id
                UNION ALL
                SELECT s.instrument_id,'U',u.started_at,u.ended_at,NULL FROM selected i
                JOIN dbo.OpenSlot s ON s.instrument_id=i.id JOIN dbo.Booking b ON b.slot_id=s.id
                JOIN dbo.UsageRecord u ON u.booking_id=b.id
                UNION ALL
                SELECT m.instrument_id,'M',m.starts_at,m.ends_at,NULL FROM selected i
                JOIN dbo.Maintenance m ON m.instrument_id=i.id
            )
            SELECT instrument_id,kind,s,e,decision FROM events WHERE s<CONVERT(datetime2,?,126) AND e>=CONVERT(datetime2,?,126)
            """;
        List<Object> args=new ArrayList<>(f.args); args.add(until.toLocalDate().toString()); args.add(from.toLocalDate().toString());
        var monthTotals=new TreeMap<YearMonth,Metrics>();
        for(var event:Server.rows(r.db,sql,args.toArray())){
            int id=(int)event.get("instrument_id");
            Metrics per=perInstrument.get(id);
            if(per==null) continue;
            LocalDateTime start=LocalDateTime.parse((String)event.get("s")),end=LocalDateTime.parse((String)event.get("e"));
            String kind=(String)event.get("kind");
            if(kind.equals("B")){
                Metrics count=new Metrics(); count.bookings=1;
                if(event.get("decision")!=null) count.reviewed=1;
                if("APPROVED".equals(event.get("decision"))) count.approved=1;
                monthTotals.computeIfAbsent(YearMonth.from(start),k->new Metrics()).add(count); per.add(count);
            } else {
                if(start.isBefore(from)) start=from;
                if(end.isAfter(until)) end=until;
                while(start.isBefore(end)){
                    YearMonth month=YearMonth.from(start);
                    LocalDateTime next=month.plusMonths(1).atDay(1).atStartOfDay();
                    if(next.isAfter(end)) next=end;
                    long seconds=Duration.between(start,next).getSeconds();
                    Metrics interval=new Metrics();
                    if(kind.equals("U")) interval.useSeconds=seconds; else interval.maintenanceSeconds=seconds;
                    monthTotals.computeIfAbsent(month,k->new Metrics()).add(interval); per.add(interval); start=next;
                }
            }
        }
        String level=!r.p("lab_id").isBlank() || !r.p("instrument_id").isBlank()?"instrument":!r.p("campus_id").isBlank()?"lab":"campus";
        var groups=new LinkedHashMap<Label,Metrics>(); var categories=new LinkedHashMap<Label,Metrics>();
        var total=new Metrics(); List<Map<String,Object>> records=new ArrayList<>();
        for(var instrument:instruments){
            int id=(int)instrument.get("id");
            Metrics values=perInstrument.get(id);
            String key=level.equals("instrument")?"id":level+"_id", name=level.equals("instrument")?"name":level+"_name";
            groups.computeIfAbsent(new Label((int)instrument.get(key),(String)instrument.get(name)), k->new Metrics()).add(values);
            categories.computeIfAbsent(new Label((int)instrument.get("category_id"),(String)instrument.get("category_name")), k->new Metrics()).add(values);
            Map<String,Object> record=values.data();
            record.put("id",id); record.put("instrument_name",instrument.get("name")); record.put("asset_code",instrument.get("asset_code"));
            records.add(record); total.add(values);
        }
        var months=new ArrayList<Map<String,Object>>();
        monthTotals.forEach((month,values)->{var row=values.data(); row.put("name",month.toString()); months.add(row);});
        return Map.of("summary",total.data(),"groups",breakdown(groups),"categories",breakdown(categories),"months",months,"records",records,"level",level);
    }
}
