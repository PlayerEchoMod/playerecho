package io.github.noncontextual.playerecho.brain.skill;

/** 锤打法那一侧能接手的两种应对（COUNTER1218）：抢高度、滑翔中按住长矛迎上去 */
public interface MaceCounter {
    /** 自己的空战招已经离地：不抢它的手 */
    boolean flying();

    default boolean committedThrow() { return false; }

    /** 现在能起的拉升里最好的一招值多少血（每 40 tick）；rocket 区分用烟花还是风弹、珍珠；起不了为 0 */
    double climbWorth(SkillContext c, boolean rocket);

    /** 滑翔中长矛迎上去扎中的概率；迎不了为 0 */
    double spearOdds(SkillContext c, int id);

    void climb(long now, boolean rocket);

    void spear(long now, int id);

    /** 躲完了，立刻重新选招 */
    void over();

    MaceCounter NONE = new MaceCounter() {
        public boolean flying() { return false; }
        public double climbWorth(SkillContext c, boolean rocket) { return 0; }
        public double spearOdds(SkillContext c, int id) { return 0; }
        public void climb(long now, boolean rocket) {}
        public void spear(long now, int id) {}
        public void over() {}
    };
}
