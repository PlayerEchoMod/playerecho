package io.github.noncontextual.playerecho.army;

import io.github.noncontextual.playerecho.unit.Rel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** relations_1207 §5 R1：§1 四类分歧与 §3 不变项，按「这一对在新入口里落到哪一层、给出什么事实」逐格断言 */
class RelationsTest {
    private record Row(String scene, Hostility.Level table, boolean nature, Rel want) {}

    private static final Row[] ROWS = {
            // §1 / §3 第 1 行：从属军的表并上总指挥军的表，Hostility.of 给出 ENEMY；各入口都只看这一个结果
            new Row("subordinate army meets a team its commander listed", Hostility.Level.ENEMY, false, Rel.ENEMY),
            // §1 / §3 第 2 行：独立敌方召唤 = 一人军队，表是所有人（双向）
            new Row("solo boss looks at a player not on its team", Hostility.Level.ENEMY, false, Rel.ENEMY),
            new Row("an army soldier looks at a solo boss", Hostility.Level.ENEMY, false, Rel.ENEMY),
            // §1 / §3 第 3 行：Boss 自动技能看队伍表
            new Row("boss auto skills, player on a listed team", Hostility.Level.ENEMY, false, Rel.ENEMY),
            // §1 / §3 第 4 行：sr.enemy 是天性层
            new Row("boss auto skills, player tagged sr.enemy", Hostility.Level.NEUTRAL, true, Rel.ENEMY),
            // §3 不变：召唤者与敌方召唤（Boss 军表的 hostilePlayer）
            new Row("enemy summon looks at its summoner", Hostility.Level.ENEMY, false, Rel.ENEMY),
            // §3 不变：友军 Boss 走普通表，表空即中立
            new Row("friendly boss, unlisted player", Hostility.Level.NEUTRAL, false, Rel.NEUTRAL),
            new Row("angry neutral mob", Hostility.Level.NEUTRAL, true, Rel.ENEMY),
            new Row("calm neutral mob, unlisted", Hostility.Level.NEUTRAL, false, Rel.NEUTRAL),
    };

    @Test void layersCombineOneAnswerPerPair() {
        for (Row r : ROWS) assertEquals(r.want(), Relations.decide(r.table(), r.nature()), r.scene());
    }

    @Test void kinIsNeverHostileAndHostileIsNeverKin() {
        for (Rel r : Rel.values()) assertFalse(r.friendly() && r.hostile(), r.name());
        assertTrue(Rel.SELF.friendly() && Rel.MY_LEADER.friendly() && Rel.SAME_ARMY.friendly() && Rel.ALLY.friendly());
        assertFalse(Rel.NEUTRAL.friendly() || Rel.NEUTRAL.hostile(), "neutral: only a counter record or an order makes it a target (Stance)");
        assertTrue(Rel.ENEMY.hostile() && Rel.PRIORITY.hostile());
    }
}
