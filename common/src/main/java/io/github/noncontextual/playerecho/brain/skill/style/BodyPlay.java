package io.github.noncontextual.playerecho.brain.skill.style;

import io.github.noncontextual.playerecho.brain.core.Contact;
import io.github.noncontextual.playerecho.brain.skill.ActionBook;
import io.github.noncontextual.playerecho.brain.skill.Skill;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;

import java.util.ArrayList;
import java.util.List;

/**
 * 两个人换一副身体（多了抗火、抗性，站到了别处），我已有的动作里最划算的一个值多少。动作自己登记，问的人不认招名。
 * 登记的分数会用到 {@link Composition#after}，所以不能在 Composition 的预演里问
 */
public final class BodyPlay {
    @FunctionalInterface
    public interface Worth {
        /** 他 = 当前目标，没有目标为 null；现在做不了为 0 */
        double of(SkillContext c, Contact.Body mine, Contact.Body his);
    }

    private record Entry(Skill skill, SkillContext c, Worth worth) {}

    private static final ActionBook.Key<BodyPlay> BOOK = new ActionBook.Key<>(BodyPlay::new);
    private final List<Entry> entries = new ArrayList<>();

    private BodyPlay() {}

    public static void add(SkillContext c, Skill skill, Worth worth) {
        BOOK.register(c).entries.add(new Entry(skill, c, worth));
    }

    static double best(SkillContext c, Contact.Body mine, Contact.Body his) {
        var book = BOOK.get(c);
        if (book == null) return 0;
        double best = 0;
        for (int i = 0; i < book.entries.size(); i++) {
            var e = book.entries.get(i);
            if (e.skill.tier(e.c.habit) > 0) best = Math.max(best, e.worth.of(e.c, mine, his));
        }
        return best;
    }
}
