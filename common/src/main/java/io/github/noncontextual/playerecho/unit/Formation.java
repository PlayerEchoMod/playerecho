package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.FormationKind;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** NULL 的战术阵型（面板名字、图标）；阵位与接近点的几何在 brain/core/CommandLayer（docs/SKILLS.md §6.7） */
public enum Formation {
    FREE("各自为战", Items.IRON_SWORD, "各自冲向最近的敌人");

    final String label;
    final Item icon;
    final String note;
    public final FormationKind kind = FormationKind.FREE;

    Formation(String label, Item icon, String note) {
        this.label = label;
        this.icon = icon;
        this.note = note;
    }
}
