package io.github.noncontextual.playerecho.brain.skill.flight;

import io.github.noncontextual.playerecho.brain.core.Ballistics;

/** A submitted click is not an execution. Observe complete native input/report frames before another attempt. */
public final class FireworkRequest {
    static final int REPORT_WINDOW=4,OBSERVATIONS=2;
    private long sent=Long.MIN_VALUE,lastFrame,consumedAt=Long.MIN_VALUE,submissions;
    private int stock,frames,maxLife;
    private boolean initialBoost,sawNoBoost,reported;

    public boolean pending(){return sent!=Long.MIN_VALUE;}
    /** Same decision, before native item execution: do not clear an older or possibly consumed request. */
    public long submission(){return submissions;}
    public boolean rejectUnexecuted(long now,long expectedSubmission){
        if(!pending()||sent!=now||submissions!=expectedSubmission||possiblyConsumed())return false;
        reset();return true;
    }
    public boolean possiblyConsumed(){return consumedAt!=Long.MIN_VALUE;}
    public void reset(){sent=consumedAt=Long.MIN_VALUE;frames=0;reported=false;}
    public void submit(long now,int stock,int flight,boolean boosting){
        submissions++;sent=lastFrame=now;this.stock=stock;frames=0;consumedAt=Long.MIN_VALUE;
        reported=false;maxLife=Ballistics.fireworkLifeMax(Math.max(0,flight));initialBoost=boosting;sawNoBoost=!boosting;
    }
    /** Returns only newly witnessed consumption/propulsion, never an arbitration grant. */
    public boolean observe(long now,int stock,boolean possibleConsumption,boolean boosting){
        if(!pending()||now<=sent)return false;
        if(now>lastFrame){frames=Math.min(OBSERVATIONS,frames+1);lastFrame=now;}
        boolean freshReport=possibleConsumption&&!reported;
        if(freshReport)reported=true;
        if(!possiblyConsumed()&&(possibleConsumption||stock<this.stock))consumedAt=Math.min(now,sent+REPORT_WINDOW);
        if(!boosting)sawNoBoost=true;
        if(boosting&&(reported||!initialBoost||sawNoBoost)){
            boolean confirmed=freshReport||!reported;reset();return confirmed;
        }
        // A stock decrease alone may be a drop/container transfer. Hold conservatively, but do not call it a confirmed launch.
        return freshReport;
    }
    public boolean expired(long now){
        if(!pending()||frames<OBSERVATIONS||now-sent<REPORT_WINDOW)return false;
        // Consumption without observed propulsion can be a delayed/failed deployment. Do not blindly spend again.
        return !possiblyConsumed()||now-consumedAt>=maxLife+REPORT_WINDOW;
    }
}
