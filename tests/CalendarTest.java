package calendar.ks;
import java.util.*;
import me.jxl.kiosk.plugins.PluginHost;
import static calendar.ks.CalendarPlugin.*;
public final class CalendarTest {
 static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
 static double d(Map<?,?> m,String k){return ((Number)m.get(k)).doubleValue();}
 static final class FakeHost implements PluginHost {
  Map<String,Object> published;
  int calls;
  boolean fail, malformed, split, failRight, alwaysTooLarge;
  String requestFrom, requestUntil;
  final List<String> logs=new ArrayList<>();
  final List<String> windows=new ArrayList<>();
  public void subscribe(String e){check(e.equals("dashboard.cards"),"visibility subscription");}
  public void executeCommand(String c,Map<String,Object> a,CommandCallback cb){cb.onResult(true,obj("shown",0),null);}
  public void haCall(Map<String,Object> msg,CommandCallback cb){
   calls++; check("calendar".equals(msg.get("domain")) && "get_events".equals(msg.get("service")) && Boolean.TRUE.equals(msg.get("return_response")),"read-only HA service");
   String id=(String)map(msg.get("target")).get("entity_id"); requestFrom=str(map(msg.get("service_data")).get("start_date_time"));
   requestUntil=str(map(msg.get("service_data")).get("end_date_time"));
   windows.add(requestFrom+" / "+requestUntil);
   if(fail){cb.onResult(false,obj("code","connection_lost","message","Home Assistant lost its connection"),"connection_lost: Home Assistant lost its connection");return;}
   if(malformed){cb.onResult(true,obj("response",obj(id,obj())),null);return;}
   if(split){
    Calendar middle=DayLayout.midnight(System.currentTimeMillis()); middle.add(Calendar.DATE,7);
    long boundary=middle.getTimeInMillis();
    if(alwaysTooLarge || (parse(requestFrom)<boundary && parse(requestUntil)>boundary)){
     cb.onResult(false,obj("code","too_large","message","The result is larger than 32 KB"),"too_large: The result is larger than 32 KB");
     return;
    }
    if(failRight && parse(requestFrom)>=boundary){
     cb.onResult(false,obj("code","timeout","message",""),"timeout");
     return;
    }
    Calendar start=(Calendar)middle.clone(); start.add(Calendar.DATE,-1);
    Calendar end=(Calendar)middle.clone(); end.add(Calendar.DATE,1);
    response(cb,id,Collections.singletonList(obj("summary","Away","start",fmt("yyyy-MM-dd",start.getTimeInMillis()),
        "end",fmt("yyyy-MM-dd",end.getTimeInMillis()),"description","Multi-day calendar entry","location","London")));
    return;
   }
   long now=System.currentTimeMillis();
   List<Map<String,Object>> events=Arrays.asList(obj("summary","Later","start",iso(new Date(now+7200000)),"end",iso(new Date(now+10800000))),obj("summary","Earlier","start",iso(new Date(now+3600000)),"end",iso(new Date(now+5400000))),obj("summary","Past","start",iso(new Date(now-7200000)),"end",iso(new Date(now-3600000))));
   response(cb,id,events);
  }
  private void response(CommandCallback cb,String id,List<?> events){
   cb.onResult(true,obj("context",obj("id","01KQ1D31MG307NFCVTEYC133VS","parent_id",null,"user_id","88b343258e6647d191afe77251c1388d"),
       "response",obj(id,obj("events",events))),null);
  }
  public void publishCardData(String k,Map<String,Object> d){check(k.equals("calendar"),"data key");published=d;}
  public void status(String m,boolean error){}
  public void log(String message){logs.add(message);}
  public void showWindow(String title,String message,String buttonLabel){throw new AssertionError("Unexpected window");}
  public void hideWindow(){throw new AssertionError("Unexpected window");}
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
  List<?> allDay=(List<?>)day.get("allDay");
  check(allDay.size()==1,"all-day strip");
  Map<?,?> strip=map(allDay.get(0));
  check(d(strip,"x")==68 && d(strip,"y")==252 && d(strip,"w")==910 && d(strip,"h")==28 && d(strip,"r")==6,
      "numeric all-day clip rectangle");
  check(((List<?>)day.get("grid")).size()==13,"hour boundaries");
  Map<?,?> past=map(blocks.get(0)); check(Boolean.TRUE.equals(past.get("ended")),"past event retained");
  check(d(past,"r")==5 && "Past".equals(past.get("title")) && "09:00 – 09:30".equals(past.get("time")),
      "timed clip radius, title and time");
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
   h.fail=true; plugin.execute("refresh",Collections.emptyMap());check(((List<?>)h.published.get("events")).size()==4,"retain cache on failure");check(str(h.published.get("status")).contains("connection_lost"),"structured bridge error in status");
   check(str(map(h.published.get("day")).get("footer")).contains("connection_lost"),"bridge error in Day card");
   check(h.logs.get(0).contains("calendar.family") && h.logs.get(0).contains(h.requestFrom),"request context in logs");
   plugin.onEvent("ks.dashboard.cards",obj("shown",0)); h.fail=false; plugin.onEvent("ks.dashboard.cards",obj("shown",1));check(h.calls==6,"refresh on show");
   check(str(h.published.get("status")).isEmpty(),"status recovers");
   long midnight=DayLayout.midnight(System.currentTimeMillis()).getTimeInMillis();
   check(parse(h.requestFrom)==midnight,"request starts at midnight to retain past events");
   plugin.execute("previousDay",Collections.emptyMap());
   Calendar yesterday=DayLayout.midnight(System.currentTimeMillis()); yesterday.add(Calendar.DATE,-1);
   check(h.calls==8 && parse(h.requestFrom)==yesterday.getTimeInMillis(),"previous day fetch extends coverage");
   check(Boolean.FALSE.equals(map(h.published.get("day")).get("today")),"previous date displayed");
   plugin.execute("today",Collections.emptyMap());
   check(Boolean.TRUE.equals(map(h.published.get("day")).get("today")),"today navigation");
   plugin.execute("nextDay",Collections.emptyMap());
   check(Boolean.FALSE.equals(map(h.published.get("day")).get("today")),"next day navigation");
   plugin.configure(obj("calendars",Collections.emptyList()));check(((List<?>)h.published.get("events")).isEmpty(),"config clears removed calendar data");
  }finally{plugin.stop();}
  FakeHost splitHost=new FakeHost();
  splitHost.split=true;
  CalendarPlugin splitPlugin=new CalendarPlugin();
  try {
   splitPlugin.start(splitHost,obj("calendars",Collections.singletonList(obj("calendar","calendar.family"))));
   splitPlugin.onEvent("ks.dashboard.cards",obj("shown",1));
   check(splitHost.calls==3,"oversized request retried as two bounded windows");
   String[] original=splitHost.windows.get(0).split(" / ");
   String[] left=splitHost.windows.get(1).split(" / ");
   String[] right=splitHost.windows.get(2).split(" / ");
   check(left[0].equals(original[0]) && left[1].equals(right[0]) && right[1].equals(original[1]),"split covers the original window without a gap");
   check(((List<?>)splitHost.published.get("events")).size()==1,"multi-day event deduplicated across a split");
   check(splitHost.logs.get(0).contains("too_large"),"split reason logged");
   splitHost.failRight=true;
   splitPlugin.execute("refresh",Collections.emptyMap());
   check(((List<?>)splitHost.published.get("events")).size()==1,"failed split preserves the cache");
   check(str(splitHost.published.get("status")).contains("timeout"),"failed split exposes the underlying error");
   splitHost.malformed=true;
   splitPlugin.execute("refresh",Collections.emptyMap());
   check(splitHost.calls==7 && str(splitHost.published.get("status")).contains("missing calendar events list"),"malformed result reported without splitting");
   check(((List<?>)splitHost.published.get("events")).size()==1,"malformed result preserves the cache");
  } finally {splitPlugin.stop();}
  FakeHost largeDay=new FakeHost();
  largeDay.split=true;
  largeDay.alwaysTooLarge=true;
  CalendarPlugin largeDayPlugin=new CalendarPlugin();
  try {
   largeDayPlugin.start(largeDay,obj("calendars",Collections.singletonList(obj("calendar","calendar.family"))));
   largeDayPlugin.onEvent("ks.dashboard.cards",obj("shown",1));
   Calendar next=DayLayout.midnight(parse(largeDay.requestFrom));
   next.add(Calendar.DATE,1);
   check(parse(largeDay.requestUntil)==next.getTimeInMillis(),"splitting stops at one local day");
   check(str(largeDay.published.get("status")).contains("one day exceeds"),"single-day limit reported");
  } finally {largeDayPlugin.stop();}
  System.out.println("PASS: API errors, adaptive splitting, spanning-event deduplication, malformed responses, ISO offsets, DST, all-day events, invalid events, deduplication of sources, visibility, sorting, filtering, seven-day data, failure cache, reconfiguration, timeline duration, overlap layout, overnight clipping, all-day strip and day navigation.");
 }
}
