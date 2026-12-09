package calendar.ks;
import java.util.*;
import me.jxl.kiosk.plugins.PluginHost;
import static calendar.ks.CalendarPlugin.*;
public final class CalendarTest {
 static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
 static double d(Map<?,?> m,String k){return ((Number)m.get(k)).doubleValue();}
 static final class FakeHost implements PluginHost {
  Map<String,Object> published; int calls; boolean fail; String requestFrom;
  public void subscribe(String e){check(e.equals("dashboard.cards"),"visibility subscription");}
  public void executeCommand(String c,Map<String,Object> a,CommandCallback cb){cb.onResult(true,obj("shown",0),null);}
  public void haCall(Map<String,Object> msg,CommandCallback cb){
   calls++; check("calendar".equals(msg.get("domain")) && "get_events".equals(msg.get("service")) && Boolean.TRUE.equals(msg.get("return_response")),"read-only HA service");
   String id=(String)map(msg.get("target")).get("entity_id"); requestFrom=str(map(msg.get("service_data")).get("start_date_time"));
   if(fail){cb.onResult(false,null,"unreachable");return;}
   long now=System.currentTimeMillis();
   List<Map<String,Object>> events=Arrays.asList(obj("summary","Later","start",iso(new Date(now+7200000)),"end",iso(new Date(now+10800000))),obj("summary","Earlier","start",iso(new Date(now+3600000)),"end",iso(new Date(now+5400000))),obj("summary","Past","start",iso(new Date(now-7200000)),"end",iso(new Date(now-3600000))));
   cb.onResult(true,obj("response",obj(id,obj("events",events))),null);
  }
  public void publishCardData(String k,Map<String,Object> d){check(k.equals("calendar"),"data key");published=d;}
  public void status(String m,boolean error){}
 }
 public static void main(String[] args){
  TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"));
  check(parse("2026-12-09T12:00:00+00:00")==parse("2026-12-09T13:00:00+01:00"),"offset conversion");
  check(parse("2026-12-09T12:00:00.123Z")==parse("2026-12-09T12:00:00Z"),"fractional seconds");
  check(parse("2026-02-30")==Long.MIN_VALUE,"invalid date");
  check(parse("2026-03-30")-parse("2026-03-29")==23*3600000L,"DST all-day boundaries");
  Source s=new Source("calendar.family","Family","#4285F4");
  List<Event> parsed=parseEvents(Arrays.asList(obj("summary","All day","start","2026-12-09","end","2026-12-10"),obj("summary","Bad","start","2026-12-10","end","2026-12-09")),s);
  check(parsed.size()==1 && parsed.get(0).allDay,"all-day and invalid event handling");
  long today=parse("2026-12-09T12:50:00Z");
  List<Event> sample=Arrays.asList(
   new Event(parse("2026-12-08"),parse("2026-12-11"),true,"All day","",s),
   new Event(parse("2026-12-09T09:00:00Z"),parse("2026-12-09T09:30:00Z"),false,"Past","",s),
   new Event(parse("2026-12-09T11:00:00Z"),parse("2026-12-09T12:00:00Z"),false,"Two A","",s),
   new Event(parse("2026-12-09T11:00:00Z"),parse("2026-12-09T12:00:00Z"),false,"Two B","",s),
   new Event(parse("2026-12-09T14:00:00Z"),parse("2026-12-10T02:00:00Z"),false,"Overnight","",s),
   new Event(parse("2026-12-09T14:00:00Z"),parse("2026-12-09T16:00:00Z"),false,"Three A","",s),
   new Event(parse("2026-12-09T14:00:00Z"),parse("2026-12-09T16:00:00Z"),false,"Three B","",s),
   new Event(parse("2026-12-09T16:30:00Z"),parse("2026-12-09T17:00:00Z"),false,"Wide after","",s));
  Map<String,Object> day=DayLayout.build(sample,today,0,8,20,"");
  List<?> blocks=(List<?>)day.get("blocks");
  check(blocks.size()==7,"all timed events including past");
  check(((List<?>)day.get("allDay")).size()==1,"all-day strip");
  check(((List<?>)day.get("grid")).size()==13,"hour boundaries");
  Map<?,?> past=map(blocks.get(0)); check(Boolean.TRUE.equals(past.get("ended")),"past event retained");
  check(Math.abs(d(past,"h")-((Number)day.get("scale")).doubleValue()*30+2)<0.0001,"duration geometry");
  for(int a=0;a<blocks.size();a++)for(int b=a+1;b<blocks.size();b++){
   Map<?,?> x=map(blocks.get(a)),y=map(blocks.get(b));
   boolean overlapX=d(x,"x")<d(y,"x")+d(y,"w") && d(y,"x")<d(x,"x")+d(x,"w");
   boolean overlapY=d(x,"y")<d(y,"y")+d(y,"h") && d(y,"y")<d(x,"y")+d(x,"h");
   check(!(overlapX&&overlapY),"timed rectangles never collide");
  }
  Map<?,?> overnight=map(blocks.get(3)),wide=map(blocks.get(6));
  check("Overnight".equals(overnight.get("title")) && Math.abs(d(overnight,"y")+d(overnight,"h")-1254)<0.01,"overnight clipped at visible end");
  check(d(wide,"w")>d(overnight,"w")*1.9,"later event expands across free lanes");
  check(((List<?>)DayLayout.build(sample,today,1,0,8,"").get("blocks")).size()==1,"overnight visible next morning");
  FakeHost h=new FakeHost(); CalendarPlugin plugin=new CalendarPlugin();
  Map<String,Object> settings=obj("calendars",Arrays.asList(obj("calendar","calendar.family","label","Family","color","#4285F4"),obj("calendar","calendar.work","label","Work","color","#E67E22"),obj("calendar","light.invalid"),obj("calendar","calendar.family")),"days",14,"refreshMinutes",5);
  try {
   plugin.start(h,settings); check(h.calls==0,"no polling while hidden");
   plugin.onEvent("ks.dashboard.cards",obj("shown",1));check(h.calls==2,"two valid distinct calendars");
   List<?> rows=(List<?>)h.published.get("events"); check(rows.size()==4,"past events removed"); check("Earlier".equals(map(rows.get(0)).get("title")),"chronological ordering");
   check(((List<?>)h.published.get("week")).size()==7,"seven days");
   h.fail=true; plugin.execute("refresh",Collections.emptyMap());check(((List<?>)h.published.get("events")).size()==4,"retain cache on failure");check(!str(h.published.get("status")).isEmpty(),"error status");
   plugin.onEvent("ks.dashboard.cards",obj("shown",0)); h.fail=false; plugin.onEvent("ks.dashboard.cards",obj("shown",1));check(h.calls==6,"refresh on show");
   check(str(h.published.get("status")).isEmpty(),"status recovers");
   long midnight=DayLayout.midnight(System.currentTimeMillis()).getTimeInMillis();
   check(parse(h.requestFrom)==midnight,"request starts at midnight to retain past events");
   plugin.execute("previous-day",Collections.emptyMap());
   Calendar yesterday=DayLayout.midnight(System.currentTimeMillis()); yesterday.add(Calendar.DATE,-1);
   check(h.calls==8 && parse(h.requestFrom)==yesterday.getTimeInMillis(),"previous day fetch extends coverage");
   check(Boolean.FALSE.equals(map(h.published.get("day")).get("today")),"previous date displayed");
   plugin.execute("today",Collections.emptyMap());
   check(Boolean.TRUE.equals(map(h.published.get("day")).get("today")),"today navigation");
   plugin.execute("next-day",Collections.emptyMap());
   check(Boolean.FALSE.equals(map(h.published.get("day")).get("today")),"next day navigation");
   plugin.configure(obj("calendars",Collections.emptyList()));check(((List<?>)h.published.get("events")).isEmpty(),"config clears removed calendar data");
  }finally{plugin.stop();}
  System.out.println("PASS: ISO offsets, DST, all-day events, invalid events, deduplication of sources, visibility, sorting, filtering, seven-day data, failure cache, reconfiguration, timeline duration, overlap layout, overnight clipping, all-day strip and day navigation.");
 }
}
