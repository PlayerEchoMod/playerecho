package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.brain.core.ModLog;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import java.util.*;

public class OwnRocketFlightGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_own_rocket_order",structure="fakesoldiers-gametest:arena_escape",maxTicks=400)
    public void normalSameWorldOwnRocketHasObservedGlidePositionThenImpulse(GameTestHelper ctx){
        String name="gt_own_rocket_order";var chunks=new HashSet<ChunkPos>();
        ctx.assertTrue(ctx.getRelativeBounds().contains(new Vec3(110.5,1,140.5)),"spawn must be inside the declared flight arena");
        for(int x=80;x<=160;x++)for(int z=100;z<=210;z++){
            var at=ctx.absolutePos(new BlockPos(x,0,z));var c=new ChunkPos(at);if(chunks.add(c))ctx.getLevel().setChunkForced(c.x,c.z,true);
            ctx.getLevel().getChunk(at);ctx.getLevel().setBlock(at,Blocks.STONE.defaultBlockState(),3);
        }
        CritFixGameTests.spawn(ctx,name,new Vec3(110.5,1,140.5),0);
        boolean[] setup={false},requested={false},done={false};int[] base={0};long[] jumpAt={Long.MIN_VALUE/2},began={0};UUID[] id={null};Vec3[] previous={null};
        OwnRocketFlightProbe.Trace[] observed={null};
        Runnable cleanup=()->{if(id[0]!=null)OwnRocketFlightProbe.remove(id[0]);CritFixGameTests.kill(ctx,name);for(var c:chunks)ctx.getLevel().setChunkForced(c.x,c.z,false);};
        ctx.failIfEver(()->{
            if(done[0])return;
            var p=ctx.getLevel().getServer().getPlayerList().getPlayerByName(name);if(p==null||p.tickCount<3)return;
            try{
                if(!setup[0]){
                    setup[0]=true;id[0]=p.getUUID();began[0]=ctx.getTick();previous[0]=p.position();
                    p.getInventory().clearContent();p.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.ELYTRA));p.getInventory().setItem(0,new ItemStack(Items.FIREWORK_ROCKET,4));
                    base[0]=p.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET));observed[0]=OwnRocketFlightProbe.track(p);
                    ctx.assertTrue(!p.getAbilities().flying,"fixture uses a real survival wing, not creative flight");
                }
                ctx.assertTrue(id[0].equals(p.getUUID())&&p.isAlive(),"native observations retain the same living actor");
                ctx.assertTrue(p.position().distanceTo(previous[0])<6,"no actor teleport or velocity assistance");previous[0]=p.position();
                var in=BotInput.of(p);in.release(p);BotInput.look(p,0,-10);BotInput.hold(p,0);
                long now=ctx.getTick();
                if(!p.isFallFlying()){
                    if(now-jumpAt[0]>=2){in.jump=true;jumpAt[0]=now;}
                }else if(!requested[0]){BotInput.use(p);requested[0]=true;}
                var t=observed[0];ctx.assertTrue(t.failure==null,t.failure==null?"":t.failure);
                int used=p.getStats().getValue(Stats.ITEM_USED.get(Items.FIREWORK_ROCKET))-base[0];
                if(t.samples>=8&&t.impulses>=4&&t.crossings>=4){
                    ctx.assertTrue(requested[0]&&used==1&&p.isFallFlying(),"trajectory requires one genuinely self-used native attached rocket");
                    ctx.assertTrue(t.maxPositionError<=2e-4&&t.maxImpulseError<=2e-4,"normal same-world observed position/impulse errors remain within float rounding");
                    ModLog.LOG.info("[own-rocket-order-PASS] samples={} impulses={} crossings={} nativeRocketTicks={} startupExcluded={} excludedAmbiguous={} maxPositionError={} maxImpulseError={} USED={}",t.samples,t.impulses,t.crossings,t.nativeRocketTicks,t.startupExcluded,t.ambiguous,t.maxPositionError,t.maxImpulseError,used);
                    done[0]=true;cleanup.run();ctx.succeed();return;
                }
                ctx.assertTrue(ctx.getTick()-began[0]<300,"must observe native own-rocket HEAD/TAIL and intertick samples, not merely a requested USE");
            }catch(RuntimeException failure){done[0]=true;cleanup.run();throw failure;}
        });
    }
}
