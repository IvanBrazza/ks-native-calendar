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
    private final Set<String> errors = new HashSet<>();
    private int days = 14, refreshMinutes = 5, shown = 0, generation = 0;
    private boolean busy, initial = true, pendingHistory;
    private int dayOffset=0, firstHour=8, lastHour=20;
    private long requestedFrom, requestedUntil;
    private final Map<String,Long> cacheFrom=new HashMap<>(), cacheUntil=new HashMap<>();
    private long lastAttempt, lastSuccess;
    private static final String[] COLORS = {"#4285F4", "#E67E22", "#2BAE83", "#A855F7", "#E05278", "#00A6B5", "#C29A27", "#718096"};

    @Override public synchronized void start(PluginHost h, Map<String,Object> settings) {
        host = h;
        apply(settings);
        publish();
        host.subscribe("dashboard.cards");
        host.executeCommand("getCardState", Collections.emptyMap(), (ok,data,error) -> {
            synchronized (this) { if (host != null && ok) visibility(number(map(data).get("shown"),0)); }
        });
        timer = Executors.newSingleThreadScheduledExecutor();
        timer.scheduleWithFixedDelay(() -> { synchronized (this) {
            if (host != null && shown > 0 && !busy && System.currentTimeMillis()-lastAttempt >= refreshMinutes*60000L) {
                try { refresh(); } catch (RuntimeException e) { busy=false; initial=false; errors.add("request"); publish(); }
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
        if("previous-day".equals(command))next--;
        else if("next-day".equals(command))next++;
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
        requestedFrom=from.getTimeInMillis(); requestedUntil=start.getTimeInMillis();
        fetch(token,new ArrayList<>(sources),0,iso(from.getTime()),iso(start.getTime()),0);
    }
    private void fetch(int token,List<Source> selected,int i,String from,String until,int successes) {
        if (host==null || token!=generation) return;
        if (i>=selected.size()) {
            busy=false; initial=false; if (successes>0) lastSuccess=System.currentTimeMillis(); publish(); if(pendingHistory){pendingHistory=false;refresh();} return;
        }
        Source s=selected.get(i);
        Map<String,Object> msg=obj("type","call_service","domain","calendar","service","get_events",
            "target",obj("entity_id",s.id),"service_data",obj("start_date_time",from,"end_date_time",until),"return_response",true);
        try {
            host.haCall(msg,(ok,data,error)-> { synchronized(this) {
                if (host==null || token!=generation) return;
                Object events=map(map(map(data).get("response")).get(s.id)).get("events");
                if (ok && events instanceof List) { cache.put(s.id,parseEvents((List<?>)events,s)); cacheFrom.put(s.id,requestedFrom); cacheUntil.put(s.id,requestedUntil); }
                else errors.add(s.id);
                fetch(token,selected,i+1,from,until,successes+(ok && events instanceof List?1:0));
            }});
        } catch (RuntimeException e) { errors.add(s.id); fetch(token,selected,i+1,from,until,successes); }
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
        String status=sources.isEmpty()?"Choose calendars in Plugin Manager":initial?"Loading calendar events…":!errors.isEmpty()?"Some calendars unavailable — cached events may be shown":rows.isEmpty()?"No upcoming events":"";
        if(!initial && !errors.isEmpty() && cache.isEmpty()) status="Calendar request failed — check HA connection and selected calendars";
        Calendar selected=DayLayout.midnight(now); selected.add(Calendar.DATE,dayOffset);
        String notice=sources.isEmpty()?"Choose calendars in Plugin Manager":!errors.isEmpty()?"Some calendars unavailable — cached data may be shown":!covered(selected.getTimeInMillis())?"Loading calendar…":"";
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
        Map<String,Object> row(long now){
            boolean active=start<=now && end>now;
            String when=allDay?"All day":active?"Now · until "+fmt("HH:mm",end):fmt("HH:mm",start)+" – "+fmt("HH:mm",end);
            if(!allDay && !fmt("yyyy-MM-dd",start).equals(fmt("yyyy-MM-dd",end))) when=active?"Now · until "+fmt("EEE d MMM HH:mm",end):fmt("HH:mm",start)+" – "+fmt("EEE d MMM HH:mm",end);
            return obj("title",title,"location",location,"calendar",source.label,"color",source.color,"day",fmt("EEE d MMM",Math.max(start,now)),"time",when);
        }
    }
}
