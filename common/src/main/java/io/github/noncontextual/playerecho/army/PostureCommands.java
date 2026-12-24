package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.deploy.StealthDeployment;
import io.github.noncontextual.playerecho.unit.CeremonyItems;
import io.github.noncontextual.playerecho.platform.CommandResult;
import io.github.noncontextual.playerecho.world.WorldState;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Ceremony;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 仪式、姿势与装备命令 */
public final class PostureCommands {
    private PostureCommands() {}

    /**
     * leader ceremony …（stance_v3 §6）：equip / look 只改所选编队里写了的项（没写的项各编队保持原样）；cancel = 按键与朝向清回默认（交战姿态不动）；
     * action = 即时指令，给所选编队此刻在场的兵各派一单（喷隐身按位置分团合用一瓶），做完照常。
     */
    static CommandResult ceremony(LeaderDispatcher.Issuer is, List<String> args, List<String> armies) {
        if (armies.size() != 1) return CommandResult.no("请指定一支军队的仪态");
        LeaderArmy army = LeaderArmy.of(armies.getFirst());
        if (args.isEmpty() || args.get(0).equals("show")) return CommandResult.ok("仪态：" + ceremonyShow(army));
        String op = args.get(0);
        if (op.equals("action") && args.size() == 3) {
            Ceremony.Forced kind = Ceremony.parse(Ceremony.Forced.class, args.get(1));
            SquadScope m = SquadSelectors.parseSquads(army.faction, args.get(2));
            if (kind == null || m == null) return CommandResult.no(LeaderDispatcher.CEREMONY_USE);
            Ceremony.Equip[] equipBefore = army.equips.clone();
            // 一键预设 = 喷隐身 + 所选编队的仪态设成 盔甲脱 + 主手空手 + 副手空手
            if (kind == Ceremony.Forced.STEALTH) {
                for (int n : SquadSelectors.squadSet(army.faction, m)) army.equips[n] = Ceremony.Equip.STRIPPED;
                var revealed = StealthDeployment.revealForPosture(name -> {
                    Integer squad = army.members.get(name);
                    return squad != null && m.contains(squad);
                });
                if (!WorldState.save()) {
                    System.arraycopy(equipBefore, 0, army.equips, 0, army.equips.length);
                    revealed.forEach(r -> r.remove(StealthDeployment.REVEAL_NOW));
                    LeaderArmy.resync();
                    return CommandResult.no("仪态保存失败，已恢复原设置");
                }
                army.postureApplied(m);
            }
            int n = army.force(kind, m, splashMembers(is, kind));
            return CommandResult.ok("即时指令 " + kind.label() + "：" + n + " 名（" + SquadSelectors.squadsLabel(army.faction, m) + "）" + (kind == Ceremony.Forced.STEALTH ? "，仪态 盔甲脱 + 主副手空手" : ""));
        }
        Ceremony[] before = army.ceremoniesCopy();
        Ceremony.Equip[] equipBefore = army.equips.clone();
        SquadScope mask;
        String done;
        if ((op.equals("posture") || op.equals("equip") || op.equals("look")) && args.size() >= 2 && args.size() % 2 == 0) {
            SquadScope m = SquadSelectors.parseSquads(army.faction, args.get(1));
            List<String> pairs = args.subList(2, args.size());
            if (m == null || !postureValid(op, pairs)) return CommandResult.no(LeaderDispatcher.CEREMONY_USE);
            mask = m;
            for (int n : SquadSelectors.squadSet(army.faction, mask)) {
                army.ceremonies[n] = postureKeys(army.ceremonies[n], pairs);
                army.equips[n] = postureEquip(army.equips[n], pairs);
            }
            int first = SquadSelectors.squadSet(army.faction, mask).stream().findFirst().orElse(Squad.SPECIAL);
            done = "仪态：" + postureLabel(army.equip(first), army.ceremony(first)) + "（" + SquadSelectors.squadsLabel(army.faction, mask) + "）";
        } else if (op.equals("cancel") && args.size() <= 2) {
            SquadScope m = args.size() == 2 ? SquadSelectors.parseSquads(army.faction, args.get(1)) : SquadSelectors.ALL_SQUADS;
            if (m == null) return CommandResult.no(LeaderDispatcher.CEREMONY_USE);
            mask = m;
            for (int n : SquadSelectors.squadSet(army.faction, mask)) army.ceremonies[n] = army.ceremonies[n].cleared();
            done = "按键与朝向清回默认（" + SquadSelectors.squadsLabel(army.faction, mask) + "），交战姿态不动";
        } else return CommandResult.no(LeaderDispatcher.CEREMONY_USE);
        // 隐身投送那一层（出发时的 脱甲 + 空手）让位给新下的仪态：还托管着的兵当场显装（同号角左键，不等随机错峰），BotUnit 按 postureApplied 去掉那一层
        var revealed = StealthDeployment.revealForPosture(name -> {
            Integer squad = army.members.get(name);
            return squad != null && mask.contains(squad);
        });
        if (!WorldState.save()) {
            army.ceremonies(before);
            System.arraycopy(equipBefore, 0, army.equips, 0, army.equips.length);
            revealed.forEach(r -> r.remove(StealthDeployment.REVEAL_NOW));
            LeaderArmy.resync();
            return CommandResult.no("仪态保存失败，已恢复原设置");
        }
        army.postureApplied(mask);
        return CommandResult.ok(done);
    }

    /** 隐身行军预设下，身上剩余隐身 >= 60 秒的兵只脱甲空手、不再重复喷药 */
    private static final int STEALTH_SKIP_INVIS_TICKS = 1200;

    /** 喷隐身分团用的事实：此刻在场的每名兵（小写名）→ 维度、位置、背包里有没有隐身喷溅药 */
    static java.util.Map<String, io.github.noncontextual.playerecho.brain.core.SplashClusters.Member> splashMembers(LeaderDispatcher.Issuer is, Ceremony.Forced kind) {
        java.util.Map<String, io.github.noncontextual.playerecho.brain.core.SplashClusters.Member> here = new java.util.TreeMap<>();
        for (var e : NullArmy.units().entrySet()) {
            ServerPlayer p = is.server().getPlayerList().getPlayer(e.getValue().id);
            if (p == null || !p.isAlive()) continue;
            if (kind == Ceremony.Forced.STEALTH) {
                var eff = p.getEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
                if (eff != null && (eff.isInfiniteDuration() || eff.getDuration() >= STEALTH_SKIP_INVIS_TICKS)) continue;
            }
            here.put(e.getKey().toLowerCase(java.util.Locale.ROOT), new io.github.noncontextual.playerecho.brain.core.SplashClusters.Member(e.getKey(), WorldScope.id(p),
                    p.getX(), p.getY(), p.getZ(), CeremonyItems.hasInvisibilitySplash(p)));
        }
        return here;
    }

    /** equip / look 的 &lt;项&gt; &lt;值&gt; 都认得、同一条里左右键不同时按（左右键互斥） */
    public static boolean postureValid(String op, List<String> pairs) {
        Ceremony k = Ceremony.DEFAULT;
        Ceremony.Equip e = Ceremony.Equip.DEFAULT;
        boolean left = false, right = false;
        for (int i = 0; i + 1 < pairs.size(); i += 2) {
            String key = pairs.get(i), value = pairs.get(i + 1);
            boolean keyRow = Ceremony.KEY_KEYS.contains(key), itemRow = LeaderArmy.EQUIP_ITEM_KEYS.contains(key), lookRow = Ceremony.LOOK_KEYS.contains(key);
            boolean formationRow = key.equals("formation") || key.equals("spacing") || key.equals("columns");
            if (op.equals("equip") ? !keyRow && !itemRow : op.equals("look") ? !lookRow : !keyRow && !itemRow && !lookRow && !formationRow) return false;
            if (itemRow) {
                e = e.set(key, value);
                if (e == null) return false;
                continue;
            }
            k = k.set(key, value);
            if (k == null) return false;
            if (key.equals("left") && !value.equals("none")) left = true;
            if (key.equals("right") && !value.equals("none")) right = true;
        }
        return !(left && right);
    }

    /** 按 pairs 里写了的按键 / 朝向项改一份（没写的不动；pairs 已经 postureValid） */
    public static Ceremony postureKeys(Ceremony k, List<String> pairs) {
        for (int i = 0; i + 1 < pairs.size(); i += 2) {
            if (LeaderArmy.EQUIP_ITEM_KEYS.contains(pairs.get(i))) continue;
            Ceremony next = k.set(pairs.get(i), pairs.get(i + 1));
            if (next != null) k = next;
        }
        return k;
    }

    /** 按 pairs 里写了的装备项改一份（没写的不动） */
    public static Ceremony.Equip postureEquip(Ceremony.Equip e, List<String> pairs) {
        for (int i = 0; i + 1 < pairs.size(); i += 2) {
            if (!LeaderArmy.EQUIP_ITEM_KEYS.contains(pairs.get(i))) continue;
            Ceremony.Equip next = e.set(pairs.get(i), pairs.get(i + 1));
            if (next != null) e = next;
        }
        return e;
    }

    /** 面板确认：op = posture（或 equip / look），pairs = 改过的 &lt;项&gt; &lt;值&gt; 对 */
    public static List<String> postureArgs(String op, SquadScope mask, List<String> pairs) {
        List<String> a = new ArrayList<>(List.of(op, SquadSelectors.squadsToken(mask)));
        a.addAll(pairs);
        return a;
    }

    /** 仪态的装备一组：盔甲、主 / 副手、左 / 右键 */
    static String equipLabel(Ceremony.Equip e, Ceremony k) {
        return e.summary() + "、左键 " + k.left().label() + "、右键 " + k.right().label();
    }

    /** 仪态的朝向一组：水平 / 俯仰 */
    static String lookLabel(Ceremony k) {
        return "水平 " + k.facingLabel() + "、俯仰 " + Ceremony.pitchLabel(k.pitch());
    }

    /** 仪态的动作一组：跳 / 蹲 */
    static String moveLabel(Ceremony k) {
        return "跳 " + k.jump().label() + "、蹲 " + k.crouch().label();
    }

    /** 回执：整份仪态（装备；朝向；动作） */
    static String postureLabel(Ceremony.Equip e, Ceremony k) {
        return "装备 " + equipLabel(e, k) + "；朝向 " + lookLabel(k) + "；动作 " + moveLabel(k);
    }

    /** 各编队的仪态（只列不是默认的） */
    public static String ceremonyShow(LeaderArmy army) {
        List<String> out = new ArrayList<>();
        for (int n = 0; n < Squad.COUNT; n++) {
            Ceremony k = army.ceremony(n);
            Ceremony.Equip e = army.equip(n);
            if (k.isDefault() && e.equals(Ceremony.Equip.DEFAULT)) continue;
            out.add((Squad.isPool(n) ? Squad.poolName(n) : "第" + n + "队") + "：" + postureLabel(e, k));
        }
        return out.isEmpty() ? "各编队都是默认" : String.join("｜", out);
    }
}
