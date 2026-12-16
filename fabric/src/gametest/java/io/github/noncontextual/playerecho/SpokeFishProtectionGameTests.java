package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.kits.SpokeSupplies;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

public class SpokeFishProtectionGameTests {
    private static Salmon fish(GameTestHelper ctx,List<Salmon> cleanup,Vec3 at,boolean marked) {
        var fish=ctx.spawn(EntityType.SALMON,at);
        fish.setNoAi(true);fish.setAirSupply(fish.getMaxAirSupply());
        if(marked)fish.addTag(SpokeSupplies.DRY_FISH);
        cleanup.add(fish);return fish;
    }

    private static void protectedFish(GameTestHelper ctx,Salmon fish,String stage) {
        ctx.assertTrue(fish.isAlive() && fish.getHealth()==fish.getMaxHealth() && fish.isInvulnerable()
                && fish.getTags().contains(SpokeSupplies.DRY_FISH),"marked fish must retain full native health/protection: "+stage);
    }

    private static void attackState(String stage,ServerPlayer player,Salmon target) {
        SoldierGameTests.log("AC-SPOKE-FISH-ATTACK %s attackDamage=%.3f attackSpeed=%.3f cooldown=%.4f selected=%d stack=%s targetHealth=%s targetMax=%s marked=%s invulnerable=%s",
                stage,player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE),
                player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED),player.getAttackStrengthScale(.5f),
                player.getInventory().getSelectedSlot(),player.getMainHandItem(),target==null?"-":target.getHealth(),target==null?"-":target.getMaxHealth(),
                target!=null && target.getTags().contains(SpokeSupplies.DRY_FISH),target!=null && target.isInvulnerable());
    }

    private static void chargedSword(GameTestHelper ctx,ServerPlayer player,Salmon target,String stage) {
        attackState(stage+" before",player,target);
        ctx.assertTrue(player.getMainHandItem().is(Items.DIAMOND_SWORD)
                        && player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)>=7
                        && player.getAttackStrengthScale(.5f)>=.99f,
                "weapon control requires a naturally equipped full-strength, fully recharged diamond sword: "+stage);
        player.attack(target);
        attackState(stage+" after",player,target);
    }

    @GameTest(environment="fakesoldiers-gametest:ac_spoke_fish_protection",structure="fakesoldiers-gametest:arena",maxTicks=400)
    public void normalAndCreativeWeaponsExplosionFireAndCleanup(GameTestHelper ctx) {
        var all=new ArrayList<Salmon>();
        Salmon[] legacy={null},weapon={null},fire={null},normalFire={null};
        LeaderPanelGameTests.run(ctx,"gt_fish_guard",(player,tick)->{
            try {
                if(tick==3) {
                    player.getInventory().setItem(9,player.getMainHandItem().copy());
                    attackState("equip before",player,null);
                    player.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Items.DIAMOND_SWORD));
                    attackState("equip same-tick after",player,null);
                    // Vanilla applies equipment attributes and detects the changed hand during later entity ticks.
                    legacy[0]=fish(ctx,all,new Vec3(5.5,1,8.5),true);
                    legacy[0].setInvulnerable(false);
                    boolean damaged=legacy[0].hurtServer(ctx.getLevel(),player.damageSources().playerAttack(player),100);
                    ctx.assertTrue(!damaged,"an existing marker without the new native invulnerable bit must reject its first ordinary hit immediately");
                    protectedFish(ctx,legacy[0],"legacy marker upgrade before another entity tick");
                }
                if(tick==30) {
                    var ordinary=fish(ctx,all,ctx.relativeVec(player.position().add(1.5,0,0)),false);
                    ctx.assertTrue(!ordinary.isInvulnerable() && !ordinary.getTags().contains(SpokeSupplies.DRY_FISH),"unmarked fish must retain ordinary vulnerability");
                    chargedSword(ctx,player,ordinary,"ordinary survival control");
                    ctx.assertTrue(!ordinary.isAlive(),"an actual fully charged vanilla diamond-sword attack must kill ordinary salmon");
                }
                if(tick==60) {
                    weapon[0]=fish(ctx,all,ctx.relativeVec(player.position().add(1.5,0,0)),true);
                    weapon[0].setInvulnerable(false);
                    chargedSword(ctx,player,weapon[0],"marked survival");
                    protectedFish(ctx,weapon[0],"actual survival sword attack");
                }
                if(tick==90) {
                    player.setGameMode(GameType.CREATIVE);
                    ctx.assertTrue(player.damageSources().playerAttack(player).isCreativePlayer(),"fixture attack must carry the native creative-player exception");
                    var creative=fish(ctx,all,ctx.relativeVec(player.position().add(1.5,0,0)),true);
                    creative.setInvulnerable(true);
                    chargedSword(ctx,player,creative,"marked creative");
                    protectedFish(ctx,creative,"actual creative sword attack despite native Invulnerable bypass");
                    player.setGameMode(GameType.SURVIVAL);
                }
                if(tick==120) {
                    var guarded=fish(ctx,all,new Vec3(13.5,1,5.5),true);
                    var ordinary=fish(ctx,all,new Vec3(12.5,1,5.5),false);
                    Vec3 blast=ctx.absoluteVec(new Vec3(13,1.2,5.5));
                    ctx.getLevel().explode(null,blast.x,blast.y,blast.z,2.0f,Level.ExplosionInteraction.NONE);
                    protectedFish(ctx,guarded,"real world explosion");
                    ctx.assertTrue(!ordinary.isAlive(),"the same actual explosion must kill its nearby ordinary control");
                }
                if(tick==140) {
                    fire[0]=fish(ctx,all,new Vec3(5.5,1,16.5),true);
                    normalFire[0]=fish(ctx,all,new Vec3(7.5,1,16.5),false);
                    fire[0].igniteForSeconds(5);normalFire[0].igniteForSeconds(5);
                    var guarded=fish(ctx,all,new Vec3(15.5,1,18.5),true);
                    var ordinary=fish(ctx,all,new Vec3(17.5,1,18.5),false);
                    guarded.hurtServer(ctx.getLevel(),guarded.damageSources().inWall(),100);
                    ordinary.hurtServer(ctx.getLevel(),ordinary.damageSources().inWall(),100);
                    protectedFish(ctx,guarded,"native suffocation damage source");
                    ctx.assertTrue(!ordinary.isAlive(),"ordinary fish must still die from the same suffocation source");
                }
                if(tick<205)return false;
                protectedFish(ctx,legacy[0],"existing marked fish after actual dry-land ticks");
                protectedFish(ctx,fire[0],"actual burning ticks");
                ctx.assertTrue(!normalFire[0].isAlive(),"ordinary fire control must die before its initially full air supply could expire");
                var killed=fish(ctx,all,new Vec3(12.5,1,17.5),true);
                killed.setInvulnerable(true);
                ctx.getLevel().getServer().getCommands().performPrefixedCommand(ctx.getLevel().getServer().createCommandSourceStack().withSuppressedOutput(),"kill "+killed.getStringUUID());
                ctx.assertTrue(!killed.isAlive(),"actual /kill command through native generic_kill must remain available for explicit cleanup");
                var voided=fish(ctx,all,new Vec3(14.5,1,17.5),true);
                voided.setInvulnerable(true);voided.hurtServer(ctx.getLevel(),voided.damageSources().fellOutOfWorld(),Float.MAX_VALUE);
                ctx.assertTrue(!voided.isAlive(),"native out_of_world source must retain its bypass; this is not a physical void-fall test");
                legacy[0].discard();
                ctx.assertTrue(legacy[0].isRemoved(),"explicit entity discard must remain effective");
                all.forEach(Salmon::discard);
                SoldierGameTests.log("AC-SPOKE-FISH-PROTECTION: real survival/creative sword attacks, real explosion, burning/dry ticks, inWall source rejected only for marked fish; ordinary controls die; actual /kill, out_of_world source and discard cleanup retained (physical void fall not tested)");
                return true;
            } catch(RuntimeException failure) {
                player.setGameMode(GameType.SURVIVAL);all.forEach(Salmon::discard);throw failure;
            }
        });
    }

    private static void aim(ServerPlayer player,Vec3 at) {
        Vec3 d=at.subtract(player.getEyePosition());
        player.setYRot((float)Math.toDegrees(Math.atan2(-d.x,d.z)));
        player.setXRot((float)-Math.toDegrees(Math.atan2(d.y,Math.hypot(d.x,d.z))));
    }

    private static Salmon release(GameTestHelper ctx,ServerPlayer player,InteractionHand hand,ItemStack bucket,BlockPos floor,List<Salmon> cleanup) {
        player.setItemInHand(hand,bucket);
        var box=new AABB(ctx.absolutePos(floor.above())).inflate(2);
        var before=ctx.getLevel().getEntitiesOfClass(Salmon.class,box,f->true).stream().map(Salmon::getUUID).collect(java.util.stream.Collectors.toSet());
        aim(player,ctx.absoluteVec(Vec3.atCenterOf(floor)));
        var result=player.gameMode.useItem(player,ctx.getLevel(),player.getItemInHand(hand),hand);
        var spawned=ctx.getLevel().getEntitiesOfClass(Salmon.class,box,f->!before.contains(f.getUUID()));
        ctx.assertTrue(result.consumesAction() && spawned.size()==1,"native bucket use in "+hand+" must release exactly one fish from the real held stack");
        var fish=spawned.getFirst();fish.setNoAi(true);cleanup.add(fish);return fish;
    }

    private static ItemStack collect(GameTestHelper ctx,ServerPlayer player,InteractionHand hand,Salmon fish) {
        player.setItemInHand(hand,new ItemStack(Items.WATER_BUCKET));
        var result=fish.interact(player,hand);
        ItemStack bucket=player.getItemInHand(hand);
        ctx.assertTrue(result.consumesAction() && fish.isRemoved() && bucket.is(Items.SALMON_BUCKET),"native fish interaction in "+hand+" must collect into that actual hand");
        return bucket;
    }

    private static void markedBucket(GameTestHelper ctx,ItemStack bucket) {
        var data=bucket.getOrDefault(DataComponents.BUCKET_ENTITY_DATA,CustomData.EMPTY).copyTag();
        ctx.assertTrue(data.getBooleanOr(SpokeSupplies.DRY_FISH,false) && data.getBooleanOr("Invulnerable",false),"real re-bucketing must retain both the legacy marker and native invulnerability");
        ctx.assertTrue(bucket.get(DataComponents.CUSTOM_NAME)==null && bucket.get(DataComponents.SALMON_SIZE)==Salmon.Variant.MEDIUM,"marked fish bucket must remain unnamed and medium");
        var lore=LoreAsserts.raw(bucket);
        ctx.assertTrue(lore!=null && lore.lines().stream().anyMatch(line->line.getString().equals("免疫常规伤害"))
                && lore.lines().stream().noneMatch(line->line.getStyle().isItalic()),"protection lore must be accurate and nonitalic without a custom name");
    }

    @GameTest(environment="fakesoldiers-gametest:ac_spoke_fish_roundtrip",structure="fakesoldiers-gametest:arena",maxTicks=300)
    public void legacyBucketBothHandsAndRealEntityReload(GameTestHelper ctx) {
        var all=new ArrayList<Salmon>();
        CompoundTag[] saved={null};
        LeaderPanelGameTests.run(ctx,"gt_fish_bucket",(player,tick)->{
            try {
                if(tick==3) {
                    player.getInventory().setItem(9,player.getMainHandItem().copy());
                    var untouched=new ItemStack(Items.SALMON_BUCKET);
                    var untouchedSnapshot=untouched.copy();
                    player.setItemInHand(InteractionHand.OFF_HAND,untouched);
                    var old=SpokeSupplies.fish();
                    var oldData=old.get(DataComponents.BUCKET_ENTITY_DATA).copyTag();oldData.remove("Invulnerable");
                    old.set(DataComponents.BUCKET_ENTITY_DATA,CustomData.of(oldData));
                    var first=release(ctx,player,InteractionHand.MAIN_HAND,old,new BlockPos(12,0,10),all);
                    protectedFish(ctx,first,"old marker-only main-hand bucket");
                    ctx.assertTrue(first.getVariant()==Salmon.Variant.MEDIUM && first.getCustomName()==null,"first release must retain medium variant and no custom name");
                    var main=collect(ctx,player,InteractionHand.MAIN_HAND,first);markedBucket(ctx,main);
                    ctx.assertTrue(ItemStack.matches(player.getOffhandItem(),untouchedSnapshot),"main-hand release/capture must not consume or mark the simultaneously held ordinary fish bucket");
                    var ordinaryHand=player.getOffhandItem();
                    player.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
                    player.setItemInHand(InteractionHand.MAIN_HAND,ordinaryHand);
                    var second=release(ctx,player,InteractionHand.OFF_HAND,main,new BlockPos(8,0,10),all);
                    protectedFish(ctx,second,"offhand release");
                    var off=collect(ctx,player,InteractionHand.OFF_HAND,second);markedBucket(ctx,off);
                    ctx.assertTrue(ItemStack.matches(player.getMainHandItem(),untouchedSnapshot),"offhand release/capture must leave the simultaneous ordinary main-hand bucket untouched");
                    player.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
                    var third=release(ctx,player,InteractionHand.MAIN_HAND,off,new BlockPos(10,0,12),all);
                    var view=TagValueOutput.createWithContext(ProblemReporter.DISCARDING,ctx.getLevel().registryAccess());third.saveWithoutId(view);
                    saved[0]=view.buildResult().copy();
                    ctx.assertTrue(saved[0].getBooleanOr("Invulnerable",false),"entity save must persist the native invulnerable bit");
                    // Model an old world entity containing only the persistent command tag.
                    saved[0].putBoolean("Invulnerable",false);saved[0].remove(SpokeSupplies.DRY_FISH);
                    third.discard();
                }
                if(tick<8)return false;
                var restored=EntityType.SALMON.create(ctx.getLevel(),EntitySpawnReason.COMMAND);
                ctx.assertTrue(restored!=null,"create a fresh entity for real native NBT loading");
                restored.load(TagValueInput.create(ProblemReporter.DISCARDING,ctx.getLevel().registryAccess(),saved[0]));
                ctx.assertTrue(ctx.getLevel().addFreshEntity(restored),"spawn the actual deserialized original fish after its earlier body was removed");
                all.add(restored);restored.setNoAi(true);
                boolean hurt=restored.hurtServer(ctx.getLevel(),player.damageSources().playerAttack(player),100);
                ctx.assertTrue(!hurt && restored.getVariant()==Salmon.Variant.MEDIUM && restored.getCustomName()==null,"legacy entity load must retain medium/no-name and reject lethal normal damage without health repair");
                protectedFish(ctx,restored,"old entity command-tag-only reload");
                var after=collect(ctx,player,InteractionHand.OFF_HAND,restored);markedBucket(ctx,after);
                var normal=fish(ctx,all,new Vec3(6.5,1,10.5),false);
                var ordinary=collect(ctx,player,InteractionHand.MAIN_HAND,normal);
                var normalData=ordinary.getOrDefault(DataComponents.BUCKET_ENTITY_DATA,CustomData.EMPTY).copyTag();
                ctx.assertTrue(!normalData.getBooleanOr(SpokeSupplies.DRY_FISH,false) && !normalData.getBooleanOr("Invulnerable",false),"ordinary fish collected through the same native interaction must not gain marker or immunity");
                all.forEach(Salmon::discard);
                SoldierGameTests.log("AC-SPOKE-FISH-ROUNDTRIP: real main/offhand use and capture, legacy bucket/tag-only entity reload, persistent Invulnerable, medium/no-name/lore, ordinary bucket control passed");
                return true;
            } catch(RuntimeException failure) {all.forEach(Salmon::discard);throw failure;}
        });
    }
}
