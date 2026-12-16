package io.github.noncontextual.playerecho.ui;

import java.util.function.Consumer;

/**
 * pecho_ui_1214 §1.1 选择模式（共用选择器）：目录页 0–44 的 L 只回传完整引用（《协议》§1.2，不拆前缀），R 看只读详情；
 * 特殊物品、新建、垃圾桶不画，不领用、不写入。current 那条标「✓ 已选」；presetsOnly = 用作复制源，只列预设。
 * army = 从信物面板复用：点按先查信物、不要管理员，只给选择；否则只给管理员。chosen 自己回发起格（返回不改原值）。
 */
public record PanelPick(Consumer<String> chosen, String current, boolean presetsOnly, boolean army) {
    public static PanelPick admin(String current, Consumer<String> chosen) {
        return new PanelPick(chosen, current, false, false);
    }

    public static PanelPick copySource(Consumer<String> chosen) {
        return new PanelPick(chosen, null, true, false);
    }

    public static PanelPick army(String current, Consumer<String> chosen) {
        return new PanelPick(chosen, current, false, true);
    }
}
