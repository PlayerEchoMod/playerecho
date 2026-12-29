package io.github.noncontextual.playerecho.boss;

import io.github.noncontextual.playerecho.army.ArmyWeapons;
import io.github.noncontextual.playerecho.army.NullArmy;
import io.github.noncontextual.playerecho.army.Relations;
import io.github.noncontextual.playerecho.army.SoloBots;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.kits.Abilities;
import io.github.noncontextual.playerecho.kits.FactionDefs;
import io.github.noncontextual.playerecho.unit.BotUnit;
import io.github.noncontextual.playerecho.weapons.OrbitalCannon;
import io.github.noncontextual.playerecho.weapons.WolfCannon;
import io.github.noncontextual.playerecho.world.SupplyMarks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 轨道炮竿、狼炮竿（ontology §5：资格来自手里的竿，不查军队）。独立 Bot（Wemmbu、FlameFrags 等）背包里有竿就自己放：
 * 目标 = 大脑此刻锁定的敌对玩家，冷却与射程取 Abilities 表；轨道炮散竿用完时放下 kit 里的轨道炮潜影盒、取竿、挖回（rc.4 Wemmbu 的原版补给）。
 * 召唤模板领袖的同一套动作（SoloBots.tickSolo）也走这里的 fire / 补给
 */
public final class CannonRods {
    private CannonRods() {}

    static final int CHECK_EVERY = 10, REST_TICKS = 40, MIN_COOLDOWN = 80;

    /** 放盒补给的进度：stage 1 = 已放待开（15 tick 后取竿），2 = 已取待挖回（20 tick 后）；记下维度、方块实体与原盒，防误拆替换盒或异维度同坐标盒 */
    public static final class Box {
        ServerLevel world;
        BlockPos pos;
        ShulkerBoxBlockEntity be;
        ItemStack template;
        int stage, at;

        public boolean busy() { return stage > 0; }

        boolean due(int now) { return stage > 0 && now - at >= (stage == 1 ? 15 : 20); }

        public void clear() {
            world = null;
            pos = null;
            be = null;
            template = null;
            stage = 0;
        }
    }

    private static final class State {
        final Box box = new Box();
        final Map<String, Integer> readyAt = new HashMap<>();
        int restUntil;
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    public static void clear() {
        STATES.clear();
    }

    /**
     * 谁自己放竿：独立 Bot（/pecho summon Wemmbu、FlameFrags 经 SoloBots.spawn 生成），和召唤面板点出来的内置单人模板
     * （FactionTemplateLoader.solo）：它没有首领行，领袖技能那条路不替它放
     */
    static boolean fires(BotUnit u) {
        if (SoloBots.is(u)) return true;
        var b = SummonLedger.deployment(u.incarnation);
        return b != null && FactionDefs.customArmy(b.spec.army()) && FactionTemplateLoader.builtin(b.spec.id()) != null;
    }

    /** 背包里的竿给的能力：有轨道炮竿（或装轨道炮的潜影盒）= 轨道炮，否则有狼炮竿 = 狼炮，都没有为 null */
    static String ability(ServerPlayer self) {
        if (countLooseOrbitalRods(self) > 0 || findOrbitalShulker(self) >= 0) return Abilities.ORBITAL_CANNON;
        return wolfRodSlot(self) >= 0 ? Abilities.WOLF_CANNON : null;
    }

    /** NullStrike 每 tick 调：在场的独立 Bot，O(兵数)；没竿的只查一次背包 */
    public static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        STATES.keySet().removeIf(id -> !(NullArmy.soldier(id) instanceof BotUnit u) || !fires(u));
        for (BotUnit u : NullArmy.units().values()) {
            if (!fires(u)) continue;
            ServerPlayer self = server.getPlayerList().getPlayer(u.id);
            if (self == null || !self.isAlive()) {
                STATES.remove(u.id);
                continue;
            }
            State st = STATES.get(u.id);
            if (st != null && st.box.busy()) {
                if (st.box.due(now)) BotInput.proposeItemFrame(self, "cannonRods", frame -> tickBoxResupply(st.box, self, server.getTickCount(), frame));
                continue;
            }
            if (now % CHECK_EVERY != 0) continue;
            String ability = ability(self);
            if (ability == null) continue;
            State s = st != null ? st : STATES.computeIfAbsent(u.id, id -> new State());
            ServerPlayer enemy = u.target instanceof ServerPlayer p && p.isAlive() && WorldScope.same(p, self)
                    && Relations.targetablePlayer(p) && Relations.of(self, p).hostile() ? p : null;
            if (u.command.held() || u.combatScope.combatDefendOnly()) continue;
            BotInput.proposeItemFrame(self, "cannonRods", frame -> {
                int t = server.getTickCount();
                if (Abilities.ORBITAL_CANNON.equals(ability) && resupply(s.box, self, enemy, t, frame)) return;
                if (enemy == null || t < s.restUntil || t < s.readyAt.getOrDefault(ability, 0)) return;
                if (!fire(server, self, enemy, ability, frame, self.getName().getString())) return;
                s.readyAt.put(ability, t + Math.max(MIN_COOLDOWN, Abilities.byId(ability).cooldown()));
                s.restUntil = t + REST_TICKS;
            });
        }
    }

    /** 散竿用完、手里有轨道炮潜影盒、没在滑翔、敌人不在 6 格内：放盒补给（返回 true = 这一拍用来放盒了） */
    static boolean resupply(Box box, ServerPlayer self, ServerPlayer enemy, int now, BotInput.ItemFrame frame) {
        if (countLooseOrbitalRods(self) > 0 || findOrbitalShulker(self) < 0 || self.isFallFlying()) return false;
        if (enemy != null && enemy.distanceToSqr(self) < 6 * 6) return false;
        return startBoxResupply(box, self, now, frame);
    }

    /** 放一发：轨道炮按 AutoSkills.orbitalMode 选 Stab / Nuke，狼炮在 Abilities 射程内放竿上的只数；成功后竿碎掉一根 */
    static boolean fire(MinecraftServer server, ServerPlayer self, ServerPlayer enemy, String ability, BotInput.ItemFrame frame, String who) {
        if (Abilities.ORBITAL_CANNON.equals(ability)) {
            String mode = AutoSkills.orbitalMode(server, self, enemy, m -> orbitalRodSlot(self, m) >= 0);
            if (mode == null) return false;
            int slot = orbitalRodSlot(self, mode);
            BlockPos aimed = aimedBlock(self, enemy.position(), OrbitalCannon.RANGE);
            if (aimed == null) return false;
            if (!frame.swing(slot, BotInput.ItemGesture.CONSUME,
                    () -> OrbitalCannon.launch(enemy.level(), self, aimed, mode).spawned > 0)) return false;
            playBreak(self);
            ModLog.LOG.info("[rods] {} consumed {} rod -> {}", who, mode, enemy.getName().getString());
            return true;
        }
        if (Abilities.WOLF_CANNON.equals(ability)) {
            if (enemy.distanceTo(self) > Abilities.byId(ability).maxRange()) return false;
            int slot = wolfRodSlot(self);
            if (slot < 0) return false;
            int count = WolfCannon.count(self.getInventory().getItem(slot));
            BlockPos aimed = aimedBlock(self, enemy.position(), WolfCannon.RANGE);
            if (aimed == null) return false;
            if (!frame.swing(slot, BotInput.ItemGesture.CONSUME,
                    () -> ArmyWeapons.launchWolves(enemy.level(), self, aimed, count) > 0)) return false;
            playBreak(self);
            ModLog.LOG.info("[rods] {} consumed Wolf Cannon ({}) -> {}", who, count, enemy.getName().getString());
            return true;
        }
        return false;
    }

    /** Bot 瞄敌人脚下：与真人同一条方块命中（OrbitalCannon.aimedBlock，C21）；视线到射程内没有方块（敌人在空中、脚下是虚空）不放 */
    public static BlockPos aimedBlock(ServerPlayer self, Vec3 at, int range) {
        Vec3 eye = self.getEyePosition();
        return OrbitalCannon.aimedBlock(self, eye, at.subtract(eye), range);
    }

    static int countLooseOrbitalRods(ServerPlayer self) {
        var inv = self.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) if (OrbitalCannon.isRod(inv.getItem(i))) n++;
        return n;
    }

    static int findOrbitalShulker(ServerPlayer self) {
        var inv = self.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack box = inv.getItem(i);
            if (!SupplyMarks.box(box)) continue;
            for (ItemStack inner : SupplyMarks.boxContentsCopy(box))
                if (OrbitalCannon.isRod(inner)) return i;
        }
        return -1;
    }

    /** 补给第 1 步：在脚边找合法空位，切手持原色潜影盒挥手放到世界上 */
    private static boolean startBoxResupply(Box st, ServerPlayer self, int now, BotInput.ItemFrame frame) {
        int slot = findOrbitalShulker(self);
        if (slot < 0) return false;
        ServerLevel world = self.level();
        BlockPos pos = findBoxPos(world, self.blockPosition());
        if (pos == null) return false;
        ItemStack box = self.getInventory().getItem(slot).copy();
        if (!frame.swing(slot, BotInput.ItemGesture.CONSUME,
                () -> world.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.SHULKER_BOX.defaultBlockState()))) return false;
        ShulkerBoxBlockEntity placedBe = null;
        if (world.getBlockEntity(pos) instanceof ShulkerBoxBlockEntity be) {
            List<ItemStack> items = SupplyMarks.boxContentsCopy(box);
            for (int i = 0; i < Math.min(items.size(), be.getContainerSize()); i++) be.setItem(i, items.get(i).copy());
            be.setChanged();
            placedBe = be;
        }
        world.playSound(null, pos, SoundEvents.STONE_PLACE, SoundSource.BLOCKS, 1.0f, 0.8f);
        st.world = world;
        st.pos = pos;
        st.be = placedBe;
        st.template = box;
        st.stage = 1;
        st.at = now;
        ModLog.LOG.info("[rods] {} 放下轨道炮潜影盒补给 @ {}", self.getName().getString(), pos.toShortString());
        return true;
    }

    /** 补给第 2/3 步：打开取出最多 4 根（2 Stab + 2 Nuke），随后安全切镐挖回潜影盒 */
    static void tickBoxResupply(Box st, ServerPlayer self, int now, BotInput.ItemFrame frame) {
        ServerLevel world = self.level();
        BlockPos pos = st.pos;
        if (pos == null || st.world != world || self.distanceToSqr(Vec3.atCenterOf(pos)) > 10 * 10
                || !(world.getBlockEntity(pos) instanceof ShulkerBoxBlockEntity be)
                || (st.be != null && be != st.be)) {
            st.clear();
            return;
        }
        if (st.stage == 1 && now - st.at >= 15) {
            if (!frame.swing(self.getInventory().getSelectedSlot(), BotInput.ItemGesture.BORROW)) return;
            world.playSound(null, pos, SoundEvents.SHULKER_BOX_OPEN, SoundSource.BLOCKS, 0.8f, 1.0f);
            int wantStab = 2, wantNuke = 2, took = 0;
            var inv = self.getInventory();
            for (int i = 0; i < be.getContainerSize() && (wantStab > 0 || wantNuke > 0); i++) {
                ItemStack s = be.getItem(i);
                if (!OrbitalCannon.isRod(s)) continue;
                String m = OrbitalCannon.mode(s);
                if (OrbitalCannon.STAB.equals(m) && wantStab > 0 || OrbitalCannon.NUKE.equals(m) && wantNuke > 0) {
                    int empty = inv.getFreeSlot();
                    if (empty < 0) break;
                    inv.setItem(empty, s.copy());
                    be.setItem(i, ItemStack.EMPTY);
                    if (OrbitalCannon.STAB.equals(m)) wantStab--; else wantNuke--;
                    took++;
                }
            }
            be.setChanged();
            st.stage = 2;
            st.at = now;
            ModLog.LOG.info("[rods] {} 从潜影盒取出 {} 根轨道炮", self.getName().getString(), took);
        } else if (st.stage == 2 && now - st.at >= 20) {
            // 安全切镐挥手挖回潜影盒（绝不把主手胸甲/武器换进背包），确认方块移除成功后再保留原盒组件收回
            var inv = self.getInventory();
            int pick = -1;
            for (int i = 0; i < 36; i++) if (inv.getItem(i).is(net.minecraft.tags.ItemTags.PICKAXES)) { pick = i; break; }
            if (!frame.swing(pick >= 0 ? pick : inv.getSelectedSlot(), BotInput.ItemGesture.BORROW)) return;
            List<ItemStack> rem = new ArrayList<>();
            boolean hasAny = false;
            for (int i = 0; i < be.getContainerSize(); i++) {
                ItemStack s = be.getItem(i).copy();
                if (!s.isEmpty()) hasAny = true;
                rem.add(s);
            }
            if (world.removeBlock(pos, false)) {
                world.playSound(null, pos, SoundEvents.STONE_BREAK, SoundSource.BLOCKS, 1.0f, 0.8f);
                ItemStack reclaimed = st.template != null && !st.template.isEmpty() ? st.template.copyWithCount(1) : new ItemStack(Items.SHULKER_BOX);
                if (hasAny) reclaimed.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(rem));
                else reclaimed.remove(DataComponents.CONTAINER);
                if (!inv.add(reclaimed)) self.drop(reclaimed, false);
                ModLog.LOG.info("[rods] {} 挖回轨道炮潜影盒", self.getName().getString());
            }
            st.clear();
        }
    }

    private static BlockPos findBoxPos(ServerLevel world, BlockPos origin) {
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {-1, -1}}) {
            BlockPos p = origin.offset(d[0], 0, d[1]);
            if (world.isEmptyBlock(p) && !world.getBlockState(p.below()).getCollisionShape(world, p.below()).isEmpty()) return p;
        }
        return null;
    }

    static int orbitalRodSlot(ServerPlayer self, String mode) {
        var inv = self.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (OrbitalCannon.isRod(s) && mode.equals(OrbitalCannon.mode(s))) return i;
        }
        return -1;
    }

    static int wolfRodSlot(ServerPlayer self) {
        var inv = self.getInventory();
        for (int i = 0; i < 36; i++) if (WolfCannon.isRod(inv.getItem(i))) return i;
        return -1;
    }

    private static void playBreak(ServerPlayer p) {
        var world = p.level();
        world.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ITEM_BREAK, SoundSource.PLAYERS, 0.8f, 0.8f + world.random.nextFloat() * 0.4f);
    }
}
