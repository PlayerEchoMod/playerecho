package io.github.noncontextual.playerecho;


import io.github.noncontextual.playerecho.army.TroopFixture;
import io.github.noncontextual.playerecho.army.GenerationDraft;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.BotSpawning;
import io.github.noncontextual.playerecho.deploy.NullStrike;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.HostFetch;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.stats.Stats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;

/**
 * 原 first_principles_1104 S2-2（A3）补药交战门（对手在眼前时不开背包取药）11-06 被取代：作者「要用时当场拿，1 tick（含战斗中）」，AI 助手 11-06 裁定撤掉。
 * 现验：Wraith 隐身只剩 150 tick、药只在背包里，对手 4 格外看得见：需要层不是打架时当场把药取上快捷栏（真背包事务），在打架时整套不开头、留到打完（SHORT1211 §1）；对手在喷溅范围内不扔（D7 不变），
 * 对手消失后 220 tick 内完成续药（原线 calmTicks 20 + 200，calmTicks 已删，线不改；真投掷，计数看原版 USED 统计）。
 */
public class SplashGateGameTests {
    @GameTest(environment="fakesoldiers-gametest:ac_splash_engaged",structure="fakesoldiers-gametest:arena",maxTicks=1600)
    public void wraithFetchesInvisibilityWhileEngagedAndRenewsAfterTheFight(GameTestHelper ctx) {
        int[] phase={0},baseline={0},since={0},freed={0},engaged={0},fetchedEngaged={0},txns={0};
        Husk[] enemy={null};
        LeaderPanelGameTests.run(ctx,"gt_splash_gate",(leader,tick)->{
            try {
                var server=ctx.getLevel().getServer();
                if(phase[0]==0){
                    if(tick<3)return false;
                    NullStrike.settings(leader).setCount(TroopFixture.WRAITH.bot, 1);
                    ctx.assertTrue(GenerationDraft.stage(leader).startsWith("已生成 1 名"),"stage Wraith");
                    phase[0]=1;return false;
                }
                var row=NullArmy.units().entrySet().stream().filter(e->leader.getUUID().equals(e.getValue().owner)).findFirst().orElse(null);
                if(row==null)return false;
                var unit=row.getValue();var player=server.getPlayerList().getPlayer(unit.id);
                if(player==null)return false;
                int used=player.getStats().getValue(Stats.ITEM_USED.get(Items.SPLASH_POTION));
                if(phase[0]==1){
                    ctx.assertTrue(BotSpawning.release(server,row.getKey(),ctx.getLevel(),leader.position().add(3,0,0),0,null),"release Wraith");
                    for(int slot=0;slot<36;slot++)if(player.getInventory().getItem(slot).is(Items.SPLASH_POTION))player.getInventory().setItem(slot,ItemStack.EMPTY);
                    player.getInventory().setItem(16,PotionContents.createItemStack(Items.SPLASH_POTION,Potions.LONG_INVISIBILITY));
                    player.getInventory().setItem(17,PotionContents.createItemStack(Items.SPLASH_POTION,Potions.LONG_INVISIBILITY));
                    since[0]=tick;freed[0]=0;phase[0]=10;return false;
                }
                // 11-08 作者「背包要留 5 格」（dc73a94b）起 Wraith 多余的食物在备用盒里：上面清掉药空出主包后它先开盒补给（acc091：need=SUPPLY、
                // restock FETCH → PLACE 时对手刚放下，盒子停在快捷栏、整场 handsBusy）。等这趟补给做完、身上静下来再开场景，测的仍是交战中当场取药
                if(phase[0]==10){
                    var restock=BrainProbe.of(unit).legacy("shadow.restock",io.github.noncontextual.playerecho.brain.skill.sustain.ShulkerRestock.class);
                    boolean quiet=(restock==null||!restock.working())&&!HostFetch.of(player).busy()&&!InventoryInput.inventoryOpen(player)
                            &&!BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class)&&player.containerMenu.getCarried().isEmpty();
                    freed[0]=quiet?freed[0]+1:0;
                    ctx.assertTrue(tick-since[0]<400,"Wraith body must settle (supply trip / loadout) before the scenario: restock="+(restock==null?"-":restock.working()));
                    if(freed[0]<20)return false;
                    freed[0]=0;
                    // 静下来期间续药技能可能已把药取上快捷栏：场景从「药只在主包 16 / 17」开始
                    for(int slot=0;slot<36;slot++)if(player.getInventory().getItem(slot).is(Items.SPLASH_POTION))player.getInventory().setItem(slot,ItemStack.EMPTY);
                    player.getInventory().setItem(16,PotionContents.createItemStack(Items.SPLASH_POTION,Potions.LONG_INVISIBILITY));
                    player.getInventory().setItem(17,PotionContents.createItemStack(Items.SPLASH_POTION,Potions.LONG_INVISIBILITY));
                    player.removeEffect(MobEffects.INVISIBILITY);
                    player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,150));
                    enemy[0]=SoldierGameTests.dummy(ctx,ctx.relativeVec(player.position().add(4,0,0)));
                    enemy[0].setInvulnerable(true);
                    baseline[0]=used;since[0]=tick;txns[0]=BotInput.of(player).playerTxnsDone;phase[0]=2;return false;
                }
                // 「交战」= 对手在原交战门的 12 格内且看得见（threatRange 已删，这里只当夹具的度量）
                double range=12,calm=20;
                if(phase[0]==2){
                    boolean near=player.distanceTo(enemy[0])<=range&&player.hasLineOfSight(enemy[0]);
                    if(near)engaged[0]++;
                    // 交战中药被取上快捷栏，且是兵自己完成的玩家背包事务（不是夹具挪的）
                    boolean onHotbar=BotInput.hotbar(player,st->st.is(Items.SPLASH_POTION))>=0;
                    if(near&&onHotbar&&BotInput.of(player).playerTxnsDone>txns[0])fetchedEngaged[0]++;
                    if((tick-since[0])%10==0)SoldierGameTests.log("SPLASH-GATE t=%d near=%s fetched=%d used=%d blocked=%s effect=%s need=%s targets=%d unitTarget=%s",tick-since[0],near,fetchedEngaged[0],used-baseline[0],BrainProbe.of(unit).legacy("shadow.invisibility.blockedBy()",String.class),player.getEffect(MobEffects.INVISIBILITY),BrainProbe.of(unit).need(),((java.util.List<io.github.noncontextual.playerecho.brain.core.Snapshot.EnemyView>)BrainProbe.of(unit).legacy("shadow.snap.targets",java.util.List.class)).size(),unit.target==null?"null":unit.target.getType().toShortString());
                    if(tick-since[0]>=300){
                        ctx.assertTrue(engaged[0]>=60,"fixture must keep the enemy in range and in sight: engagedTicks="+engaged[0]);
                        // 交战中（需要层 FIGHT）不开头（SHORT1211 §1，12-11 晚于 11-06）：要么当场取上了（需要层不是 FIGHT 时），要么挡在 need:fight、pending 留到打完
                        String why=BrainProbe.of(unit).legacy("shadow.invisibility.blockedBy()",String.class);
                        ctx.assertTrue(fetchedEngaged[0]>0||"need:fight".equals(why),"engaged: fetched on the spot or held for the fight, why="+why+" backpackBusy="+HostFetch.of(player).busy());
                        enemy[0].discard();enemy[0]=null;freed[0]=tick;phase[0]=3;
                        // Isolate the renewal premise: healing first (hpLow) is a separate, correct priority and not what this gate tests.
                        player.setHealth(player.getMaxHealth());
                    }
                    return false;
                }
                var effect=player.getEffect(MobEffects.INVISIBILITY);
                if(used>baseline[0]&&effect!=null&&effect.getDuration()>200){
                    SoldierGameTests.log("SPLASH-GATE renewed %d ticks after the fight (calm=%.0f)",tick-freed[0],calm);
                    return true;
                }
                ctx.assertTrue(tick-freed[0]<=calm+200,"renewal did not finish within calmTicks+200 after the fight: why="+BrainProbe.of(unit).legacy("shadow.invisibility.blockedBy()",String.class)
                        +" restock="+BrainProbe.of(unit).legacy("shadow.restock.active()",Boolean.class)+" sustain="+BrainProbe.of(unit).legacy("shadow.sustain",io.github.noncontextual.playerecho.brain.skill.sustain.Sustain.class).active(BrainProbe.of(unit).legacy("shadow.snap.tick",Long.class))+" descend="+BrainProbe.of(unit).legacy("shadow.descend.active()",Boolean.class)
                        +" pearl="+BrainProbe.of(unit).legacy("shadow.pearlEscape.active()",Boolean.class)+" escape="+BrainProbe.of(unit).legacy("shadow.escape.busy()",Boolean.class)+" maceBusy="+BrainProbe.of(unit).legacy("shadow.mace.busy()",Boolean.class)
                        +" recovery="+BrainProbe.of(unit).legacy("shadow.mace.recovery.active()",Boolean.class)+" loadout="+BrainProbe.of(unit).legacy("shadow.mace.loadout.active()",Boolean.class)+" lift="+BrainProbe.of(unit).legacy("shadow.mace.lift.active()",Boolean.class)+" need="+BrainProbe.of(unit).need());
                return false;
            } catch(RuntimeException failure){if(enemy[0]!=null)enemy[0].discard();throw failure;}
        });
    }
}
