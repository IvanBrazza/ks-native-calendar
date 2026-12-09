// SPDX-License-Identifier: Apache-2.0
package calendar.ks;

import java.util.*;
import static calendar.ks.CalendarPlugin.*;

/** Pure Java day geometry, in the vector card's 1000 x 1300 coordinate space. */
final class DayLayout {
    static final double LEFT=68, RIGHT=978, BOTTOM=1255;
    static Calendar midnight(long time) {
        Calendar c=Calendar.getInstance(); c.setTimeInMillis(time);
        c.set(Calendar.HOUR_OF_DAY,0); c.set(Calendar.MINUTE,0); c.set(Calendar.SECOND,0); c.set(Calendar.MILLISECOND,0); return c;
    }
    static double minute(long time,long lo,long hi) {
        if(time<=lo)return 0; if(time>=hi)return 1440;
        Calendar c=Calendar.getInstance(); c.setTimeInMillis(time);
        return c.get(Calendar.HOUR_OF_DAY)*60+c.get(Calendar.MINUTE)+c.get(Calendar.SECOND)/60.0;
    }
    static final class Block {
        final Event event; final double start,end; int lane, lanes=1, span=1;
        Block(Event e,double a,double b){event=e;start=a;end=b;}
    }
    static boolean overlap(Block a,Block b){return a.start<b.end && b.start<a.end;}
    static void place(List<Block> items) {
        items.sort(Comparator.comparingDouble((Block b)->b.start).thenComparing((a,b)->Double.compare(b.end,a.end)).thenComparing(b->b.event.title));
        int i=0;
        while(i<items.size()){
            int j=i; double end=items.get(i).end;
            while(j<items.size() && items.get(j).start<end){end=Math.max(end,items.get(j).end);j++;}
            List<Double> laneEnds=new ArrayList<>();
            for(int k=i;k<j;k++){
                Block b=items.get(k); int l=0; while(l<laneEnds.size() && laneEnds.get(l)>b.start)l++;
                if(l==laneEnds.size())laneEnds.add(b.end); else laneEnds.set(l,b.end); b.lane=l;
            }
            for(int k=i;k<j;k++){
                Block b=items.get(k); b.lanes=laneEnds.size();
                for(int l=b.lane+1;l<b.lanes;l++){
                    boolean free=true; for(int q=i;q<j;q++)if(items.get(q).lane==l && overlap(b,items.get(q))){free=false;break;}
                    if(!free)break; b.span++;
                }
            }
            i=j;
        }
    }
    static Map<String,Object> build(List<Event> events,long now,int offset,int firstHour,int lastHour,String notice){
        Calendar c=midnight(now); c.add(Calendar.DATE,offset); long lo=c.getTimeInMillis();
        int year=c.get(Calendar.YEAR),month=c.get(Calendar.MONTH)+1,day=c.get(Calendar.DAY_OF_MONTH);
        c.add(Calendar.DATE,1); long hi=c.getTimeInMillis();
        List<Event> allDay=new ArrayList<>(); List<Block> timed=new ArrayList<>(); int hidden=0;
        for(Event e:events){
            if(e.start>=hi||e.end<=lo)continue;
            if(e.allDay){allDay.add(e);continue;}
            double a=minute(e.start,lo,hi),b=minute(e.end,lo,hi);
            // Fall-back repeated hour: preserve a positive block when local clock jumps backwards.
            if(b<=a)b=Math.min(1440,a+Math.max(1,(e.end-e.start)/60000.0));
            a=Math.max(a,firstHour*60); b=Math.min(b,lastHour*60);
            if(b>a)timed.add(new Block(e,a,b)); else hidden++;
        }
        allDay.sort(Comparator.comparingLong((Event e)->e.start).thenComparing(e->e.title));
        int shownAll=Math.min(3,allDay.size());
        double top=250+shownAll*32+(allDay.size()>shownAll?24:0);
        double scale=(BOTTOM-top)/((lastHour-firstHour)*60.0);
        List<Map<String,Object>> allRows=new ArrayList<>(), grid=new ArrayList<>(), blocks=new ArrayList<>();
        for(int i=0;i<shownAll;i++){
            Event e=allDay.get(i);
            allRows.add(obj("x",LEFT,"y",252+i*32,"w",RIGHT-LEFT,"h",28,"r",6,
                "title",(e.start<lo?"‹ ":"")+e.title+(e.end>hi?" ›":""),"color",e.source.color));
        }
        for(int h=firstHour;h<=lastHour;h++)grid.add(obj("label",String.valueOf(h),"y",top+(h-firstHour)*60*scale));
        timed.sort(Comparator.comparingDouble((Block b)->b.start).thenComparing(b->b.event.title));
        int omitted=Math.max(0,timed.size()-60); if(omitted>0)timed=new ArrayList<>(timed.subList(0,60));
        place(timed);
        for(Block b:timed){
            Event e=b.event; double unit=(RIGHT-LEFT)/b.lanes;
            double x=LEFT+unit*b.lane+1, w=Math.max(1,unit*b.span-3);
            double y=top+(b.start-firstHour*60)*scale+1, h=Math.max(0.5,(b.end-b.start)*scale-2);
            String time=fmt("HH:mm",e.start)+" – "+fmt("HH:mm",e.end);
            if(e.start<lo)time="‹ "+fmt("d MMM HH:mm",e.start)+" – "+fmt("HH:mm",e.end); if(e.end>=hi)time=fmt("HH:mm",e.start)+" – "+fmt("d MMM HH:mm",e.end);
            blocks.add(obj("x",x,"y",y,"w",w,"h",h,"r",5,"title",e.title,"time",time,"color",e.source.color,"ended",e.end<=now));
        }
        String footer=notice;
        if(footer.isEmpty() && hidden>0)footer=hidden+" event"+(hidden==1?"":"s")+" outside visible hours";
        if(omitted>0)footer+=(footer.isEmpty()?"":" · ")+omitted+" more events not shown";
        return obj("month",fmt("MMMM yyyy",lo),"weekday",fmt("EEE",lo),"date",fmt("d",lo),"monthShort",fmt("MMM",lo).toUpperCase(Locale.getDefault()),
            "year",year,"monthNumber",month,"dayNumber",day,"today",offset==0,"top",top,"scale",scale,"first",firstHour,"last",lastHour,
            "allDay",allRows,"moreAll",Math.max(0,allDay.size()-shownAll),"grid",grid,"blocks",blocks,"footer",footer);
    }
}
