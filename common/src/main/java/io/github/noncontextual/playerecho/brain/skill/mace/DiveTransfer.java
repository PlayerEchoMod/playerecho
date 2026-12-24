package io.github.noncontextual.playerecho.brain.skill.mace;

import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A single non-renewing Net lease: prepare, adopt, prime receiver pose, then native commit. */
public final class DiveTransfer {
    public static final int OFFER_TICKS = 20;
    public record Key(long rescue, String life, String world, UUID target, int targetEntity, Object order) {}
    private final Key key;
    private final long offered;
    final GlideChoice opening;
    private SkillRun receiver;
    private long written = Long.MIN_VALUE;
    private boolean cancelled, adopted, initialized, committed;

    public DiveTransfer(Key key, long now) { this(key, now, GlideChoice.KEEP); }

    DiveTransfer(Key key, long now, GlideChoice opening) {
        this.key = Objects.requireNonNull(key);
        offered = now;
        this.opening = opening;
    }
    public Key key(){return key;}
    public boolean adopted(){return adopted;}
    public boolean initialized(){return initialized;}
    public boolean committed(){return committed;}
    public boolean cancelled(){return cancelled;}
    public boolean live(long now){return !cancelled&&now>=offered&&now-offered<=OFFER_TICKS;}
    public boolean matches(Key current,long now){return live(now)&&key.equals(current);}
    public void cancel(){cancelled=true;written=Long.MIN_VALUE;}
    public SkillRun receiver(){return receiver;}
    public void prepare(SkillRun run){if(!cancelled&&!adopted&&receiver==null)receiver=run;}
    private boolean freshGrant(long now){long age=written==Long.MIN_VALUE?Long.MAX_VALUE:now-written;return receiver!=null&&age>=0&&age<=1;}
    public void granted(List<Intent> intents,long now){
        written=Long.MIN_VALUE;
        if(!live(now)||committed||receiver==null)return;
        boolean look=false,flight=false;
        for(var it:intents)if(it.owner()==receiver){
            look|=it.has(Channel.LOOK);
            flight|=it.has(Channel.MOVE_PLANAR)&&it.has(Channel.JUMP)&&it.plan()!=null&&it.plan().flight();
        }
        if(look&&flight)written=now;
    }
    public boolean adopt(Key current,long now){
        if(adopted||!matches(current,now)||!freshGrant(now))return false;
        adopted=true;written=Long.MIN_VALUE;return true;
    }
    public void initialize(){if(adopted&&!cancelled){initialized=true;written=Long.MIN_VALUE;}}
    public boolean commit(Key current,long now){
        if(!adopted||!initialized||!matches(current,now)||!freshGrant(now))return false;
        committed=true;return true;
    }
}
