// SPDX-License-Identifier: Apache-2.0
package calendar.ks;

import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.PluginHost;
import java.text.SimpleDateFormat;
import java.text.ParsePosition;
import java.util.*;
import java.util.concurrent.*;

/** Read-only calendar data for native Flutter dashboard templates. */
public final class CalendarPlugin implements KioskPlugin {
    private PluginHost host;
    private ScheduledExecutorService timer;
    private final List<Source> sources = new ArrayList<>();
    private final Map<String,List<Event>> cache = new HashMap<>();
    private final Map<String,String> errors = new LinkedHashMap<>();
    private int days = 14, refreshMinutes = 5, shown = 0, generation = 0;
    private boolean busy, initial = true, pendingHistory;
    private int dayOffset=0, firstHour=8, lastHour=20;
    private long requestWindow;
    private int requestsInWindow;
    private final Map<String,Long> cacheFrom=new HashMap<>(), cacheUntil=new HashMap<>();
    private long lastAttempt, lastSuccess;
    private static final String[] COLORS = {"#4285F4", "#E67E22", "#2BAE83", "#A855F7", "#E05278", "#00A6B5", "#C29A27", "#718096"};

    @Override public synchronized void start(PluginHost h, Map<String,Object> settings) {
        host = h;
        timer = Executors.newSingleThreadScheduledExecutor();
        requestsInWindow=0;
        apply(settings);
        publish();
        host.subscribe("dashboard.cards");
        host.executeCommand("getCardState", Collections.emptyMap(), (ok,data,error) -> {
            synchronized (this) { if (host != null && ok) visibility(number(map(data).get("shown"),0)); }
        });
        timer.scheduleWithFixedDelay(() -> { synchronized (this) {
            if (host != null && shown > 0 && !busy && System.currentTimeMillis()-lastAttempt >= refreshMinutes*60000L) {
                refresh();
            }
        } }, 15, 15, TimeUnit.SECONDS);
    }
    @Override public synchronized void configure(Map<String,Object> settings) {
        if (host == null) return;
        apply(settings); publish(); if (shown > 0) refresh();
    }
    private void apply(Map<String,Object> settings) {
        List<Source> next = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Object rows = settings.get("calendars");
        if (rows instanceof List) for (Object row : (List<?>)rows) {
            Map<?,?> m=map(row); String id=str(m.get("calendar"));
            if (!id.matches("calendar\\.[a-z0-9_]+") || !seen.add(id)) continue;
            String label=str(m.get("label"));
            String color=str(m.get("color"));
            if (!color.matches("#[0-9a-fA-F]{6}")) color=COLORS[next.size()%COLORS.length];
            next.add(new Source(id,label.isEmpty()?id.substring(9).replace('_',' '):label,color));
            if (next.size()==8) break;
        }
        firstHour=clamp(number(settings.get("firstHour"),8),0,23);
        lastHour=clamp(number(settings.get("lastHour"),20),firstHour+1,24);
        int newDays=clamp(number(settings.get("days"),14),7,30);
        int newRefresh=clamp(number(settings.get("refreshMinutes"),5),1,30);
        if (sources.equals(next) && newDays==days && newRefresh==refreshMinutes) return;
        generation++; busy=false; pendingHistory=false; initial=true; lastAttempt=0; lastSuccess=0; cache.clear(); cacheFrom.clear(); cacheUntil.clear(); errors.clear();
        sources.clear(); sources.addAll(next); dayOffset=clamp(dayOffset,-7,newDays-1); days=newDays; refreshMinutes=newRefresh;
    }
    @Override public synchronized void onEvent(String event, Map<String,Object> payload) {
        if (host != null && "ks.dashboard.cards".equals(event)) visibility(number(payload.get("shown"),0));
    }
    private void visibility(int count) {
        boolean was=shown>0; shown=Math.max(0,count);
        if (shown>0 && !was) { publish(); refresh(); }
    }
    @Override public synchronized void execute(String command, Map<String,Object> args) {
        if(host==null)return;
        if("refresh".equals(command)){refresh();return;}
        int next=dayOffset;
        if("previousDay".equals(command))next--;
        else if("nextDay".equals(command))next++;
        else if("today".equals(command))next=0;
        else return;
        dayOffset=clamp(next,-7,days-1); publish();
        Calendar selected=DayLayout.midnight(System.currentTimeMillis()); selected.add(Calendar.DATE,dayOffset);
        if(dayOffset<0 && !covered(selected.getTimeInMillis())) {
            if(busy)pendingHistory=true; else refresh();
        }
    }
    @Override public synchronized void stop() {
        generation++; host=null; busy=false; pendingHistory=false; dayOffset=0; shown=0; if (timer!=null) timer.shutdownNow(); timer=null;
        cache.clear(); cacheFrom.clear(); cacheUntil.clear(); errors.clear(); sources.clear(); initial=true; lastSuccess=0; lastAttempt=0;
    }
    private void refresh() {
        if (host==null || busy || sources.isEmpty()) return;
        busy=true; lastAttempt=System.currentTimeMillis(); errors.clear();
        int token=++generation;
        Calendar start=DayLayout.midnight(System.currentTimeMillis());
        Calendar from=(Calendar)start.clone(); from.add(Calendar.DATE,Math.min(0,dayOffset));
        start.add(Calendar.DATE,days);
        fetch(token,new ArrayList<>(sources),0,from,start,0);
    }
    private void fetch(int token,List<Source> selected,int i,Calendar from,Calendar until,int successes) {
        if (i>=selected.size()) {
            busy=false;
            initial=false;
            if (successes>0) lastSuccess=System.currentTimeMillis();
            publish();
            if(pendingHistory){pendingHistory=false;refresh();}
            return;
        }
        Source source=selected.get(i);
        readWindow(token,source,from,until,true,(events,error) -> {
            if (error==null) {
                // Replace a calendar only after its entire window has been read.
                cache.put(source.id,events);
                cacheFrom.put(source.id,from.getTimeInMillis());
                cacheUntil.put(source.id,until.getTimeInMillis());
            } else {
                errors.put(source.id,error);
            }
            fetch(token,selected,i+1,from,until,successes+(error==null?1:0));
        });
    }

    private interface WindowResult {
        void complete(List<Event> events,String error);
    }

    private void readWindow(int token,Source source,Calendar from,Calendar until,boolean first,WindowResult result) {
        if (host==null || token!=generation) return;
        long now=System.nanoTime();
        long elapsed=now-requestWindow;
        if (requestsInWindow==0 || elapsed>=TimeUnit.SECONDS.toNanos(1)) {
            requestWindow=now;
            requestsInWindow=0;
        }
        // Leave headroom in the shared 20-command/s SDK budget during split reads.
        if (requestsInWindow>=12) {
            timer.schedule(() -> {
                synchronized(this) { readWindow(token,source,from,until,first,result); }
            },TimeUnit.SECONDS.toNanos(1)-elapsed,TimeUnit.NANOSECONDS);
            return;
        }
        requestsInWindow++;
        String start=iso(from.getTime()), end=iso(until.getTime());
        Map<String,Object> message=obj("type","call_service","domain","calendar","service","get_events",
            "target",obj("entity_id",source.id),"service_data",obj("start_date_time",start,"end_date_time",end),
            "return_response",true);
        try {
            host.haCall(message,(ok,data,error) -> {
                synchronized(this) {
                    if (host==null || token!=generation) return;
                    if (ok) {
                        Object raw=map(map(map(data).get("response")).get(source.id)).get("events");
                        if (!(raw instanceof List)) {
                            failWindow(source,start,end,"Unexpected response: missing calendar events list",result);
                            return;
                        }
                        List<?> items=(List<?>)raw;
                        List<Event> events=parseEvents(items,source);
                        if (!items.isEmpty() && events.isEmpty()) {
                            failWindow(source,start,end,"Home Assistant returned no usable event intervals",result);
                            return;
                        }
                        if (items.size()!=events.size()) {
                            host.log("calendar.get_events " + source.id + ": skipped " + (items.size()-events.size()) + " invalid events");
                        }
                        result.complete(events,null);
                        return;
                    }
                    String detail=diagnostic(error,diagnostic(str(map(data).get("message")),"Home Assistant request failed"));
                    String code=str(map(data).get("code"));
                    if ("too_large".equals(code) || detail.equals("too_large") || detail.startsWith("too_large:")) {
                        Calendar middle=splitDate(from,until);
                        if (middle!=null) {
                            if (first) host.log(windowLabel(source,start,end) + ": too_large, retrying with smaller date ranges");
                            readWindow(token,source,from,middle,false,(left,leftError) -> {
                                if (leftError!=null) {
                                    result.complete(null,leftError);
                                    return;
                                }
                                readWindow(token,source,middle,until,false,(right,rightError) -> {
                                    if (rightError==null) mergeWindows(left,right,middle.getTimeInMillis());
                                    result.complete(left,rightError);
                                });
                            });
                            return;
                        }
                        detail="too_large: one day exceeds Kiosk Satellite’s 32 KB limit";
                    } else if (!code.isEmpty() && !detail.startsWith(code)) {
                        detail=code + ": " + detail;
                    }
                    failWindow(source,start,end,detail,result);
                }
            });
        } catch (RuntimeException e) {
            failWindow(source,start,end,diagnostic(e.getMessage(),e.getClass().getSimpleName()),result);
        }
    }

    private static Calendar splitDate(Calendar from,Calendar until) {
        Calendar date=(Calendar)from.clone();
        int count=0;
        do {
            date.add(Calendar.DATE,1);
            count++;
        } while (date.before(until));
        if (count<2) return null;
        Calendar middle=(Calendar)from.clone();
        middle.add(Calendar.DATE,count/2);
        return middle;
    }

    private static void mergeWindows(List<Event> left,List<Event> right,long boundary) {
        // HA returns events that intersect the window, including ones already read on the left.
        Set<List<?>> spanning=new HashSet<>();
        for (Event event:left) if (event.end>boundary) spanning.add(event.key());
        for (Event event:right) {
            if (event.start>=boundary || !spanning.contains(event.key())) left.add(event);
        }
    }

    private void failWindow(Source source,String from,String until,String error,WindowResult result) {
        host.log(windowLabel(source,from,until) + ": " + error);
        result.complete(null,error);
    }

    private static String windowLabel(Source source,String from,String until) {
        return "calendar.get_events " + source.id + " [" + from + ", " + until + ")";
    }

    private static String diagnostic(String message,String fallback) {
        return message==null || message.trim().isEmpty()?fallback:limit(message.replaceAll("[\\p{Cntrl}]+"," ").trim(),200);
    }

    private String errorSummary() {
        Map.Entry<String,String> first=errors.entrySet().iterator().next();
        String subject=first.getKey();
        String suffix=(errors.size()>1?" · +"+(errors.size()-1)+" failed":"")+(cache.isEmpty()?"":" · Showing available data");
        return limit(subject,40)+": "+limit(first.getValue(),58)+suffix;
    }

    private boolean covered(long lo){
        Calendar next=DayLayout.midnight(lo); next.add(Calendar.DATE,1); long hi=next.getTimeInMillis();
        if(sources.isEmpty())return false;
        for(Source s:sources)if(cacheFrom.getOrDefault(s.id,Long.MAX_VALUE)>lo || cacheUntil.getOrDefault(s.id,Long.MIN_VALUE)<hi)return false;
        return true;
    }
    private void publish() {
        if (host==null) return;
        long now=System.currentTimeMillis();
        List<Event> all=new ArrayList<>(), raw=new ArrayList<>();
        for (Source s:sources) for (Event e:cache.getOrDefault(s.id,Collections.emptyList())) {raw.add(e); if(e.end>now)all.add(e);}
        all.sort(Comparator.comparingLong((Event e)->e.start).thenComparing(e->e.title).thenComparing(e->e.source.id));
        List<Map<String,Object>> rows=new ArrayList<>();
        for (Event e:all) { if(rows.size()==24) break; rows.add(e.row(now)); }
        Calendar day=Calendar.getInstance(); day.setTimeInMillis(now); day.set(Calendar.HOUR_OF_DAY,0); day.set(Calendar.MINUTE,0); day.set(Calendar.SECOND,0); day.set(Calendar.MILLISECOND,0);
        List<Map<String,Object>> week=new ArrayList<>();
        for(int i=0;i<7;i++) {
            long lo=day.getTimeInMillis(); String label=fmt("EEE",lo), date=fmt("d MMM",lo); day.add(Calendar.DATE,1); long hi=day.getTimeInMillis();
            List<Map<String,Object>> entries=new ArrayList<>(); int count=0;
            for(Event e:all) if(e.start<hi && e.end>lo) { count++; if(entries.size()<3) entries.add(obj("title",e.title,"color",e.source.color,"time",e.allDay?"All day":e.start<lo?"Continues":fmt("HH:mm",e.start))); }
            week.add(obj("label",label,"date",date,"today",i==0,"events",entries,"extra",Math.max(0,count-entries.size())));
        }
        String failure=errors.isEmpty()?"":errorSummary();
        String status=sources.isEmpty()?"Choose calendars in Plugin Manager":!failure.isEmpty()?failure:initial?"Loading calendar events…":rows.isEmpty()?"No upcoming events":"";
        Calendar selected=DayLayout.midnight(now); selected.add(Calendar.DATE,dayOffset);
        String notice=sources.isEmpty()?status:!failure.isEmpty()?failure:!covered(selected.getTimeInMillis())?"Loading calendar…":"";
        host.publishCardData("calendar",obj("events",rows,"week",week,"day",DayLayout.build(raw,now,dayOffset,firstHour,lastHour,notice),"status",status,"updated",lastSuccess==0?"":fmt("HH:mm",lastSuccess),"days",days));
        host.status(status.isEmpty()?"Calendar updated at "+fmt("HH:mm",lastSuccess):status,!errors.isEmpty());
    }
    static List<Event> parseEvents(List<?> raw,Source s) {
        List<Event> result=new ArrayList<>();
        for(Object r:raw) {
            Map<?,?> m=map(r); String start=str(m.get("start")), end=str(m.get("end"));
            long a=parse(start),b=parse(end);
            if(a==Long.MIN_VALUE || b==Long.MIN_VALUE || b<=a) continue;
            String title=str(m.get("summary")); if(title.isEmpty()) title="Untitled event";
            result.add(new Event(a,b,start.length()==10,limit(title,100),limit(str(m.get("location")),80),s));
        }
        return result;
    }
    static long parse(String s) {
        // HA service dates are YYYY-MM-DD (all-day) or ISO-8601 with a timezone.
        String normalized=s.replaceFirst("\\.\\d+(?=Z|[+-]\\d{2}:?\\d{2}$|$)","");
        for(String pattern:new String[]{"yyyy-MM-dd'T'HH:mm:ssXXX","yyyy-MM-dd'T'HH:mm:ssZ","yyyy-MM-dd'T'HH:mm:ss","yyyy-MM-dd"}) {
            SimpleDateFormat f=new SimpleDateFormat(pattern,Locale.US); f.setLenient(false);
            ParsePosition p=new ParsePosition(0); Date d=f.parse(normalized,p);
            if(d!=null && p.getIndex()==normalized.length()) return d.getTime();
        }
        return Long.MIN_VALUE;
    }
    static String iso(Date d) { return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX",Locale.US).format(d); }
    static String fmt(String pattern,long ms) { return new SimpleDateFormat(pattern,Locale.getDefault()).format(new Date(ms)); }
    static String limit(String s,int n) { return s.length()<=n?s:s.substring(0,n-1)+"…"; }
    static String str(Object o) { return o instanceof String?(String)o:""; }
    static Map<?,?> map(Object o) { return o instanceof Map?(Map<?,?>)o:Collections.emptyMap(); }
    static int number(Object o,int def) { return o instanceof Number?((Number)o).intValue():def; }
    static int clamp(int n,int a,int b) { return Math.max(a,Math.min(b,n)); }
    static Map<String,Object> obj(Object... pairs) { Map<String,Object> m=new LinkedHashMap<>(); for(int i=0;i<pairs.length;i+=2)m.put((String)pairs[i],pairs[i+1]); return m; }
    static final class Source {
        final String id,label,color;
        Source(String id,String label,String color){this.id=id;this.label=limit(label,40);this.color=color;}
        @Override public boolean equals(Object o){if(!(o instanceof Source))return false;Source s=(Source)o;return id.equals(s.id)&&label.equals(s.label)&&color.equals(s.color);}
        @Override public int hashCode(){return Objects.hash(id,label,color);}
    }
    static final class Event {
        final long start,end; final boolean allDay; final String title,location; final Source source;
        Event(long a,long b,boolean all,String t,String l,Source s){start=a;end=b;allDay=all;title=t;location=l;source=s;}
        List<?> key(){return Arrays.asList(start,end,allDay,title,location);}
        Map<String,Object> row(long now){
            boolean active=start<=now && end>now;
            String when=allDay?"All day":active?"Now · until "+fmt("HH:mm",end):fmt("HH:mm",start)+" – "+fmt("HH:mm",end);
            if(!allDay && !fmt("yyyy-MM-dd",start).equals(fmt("yyyy-MM-dd",end))) when=active?"Now · until "+fmt("EEE d MMM HH:mm",end):fmt("HH:mm",start)+" – "+fmt("EEE d MMM HH:mm",end);
            return obj("title",title,"location",location,"calendar",source.label,"color",source.color,"day",fmt("EEE d MMM",Math.max(start,now)),"time",when);
        }
    }
}
