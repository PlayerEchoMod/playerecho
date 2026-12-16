package io.github.noncontextual.playerecho.ui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** 鸣谢（开发者工具「鸣谢」，作者 11-07）：唯一一份名单，加人只改 ALL */
final class Credits {
    private Credits() {}

    /** title = 分节（我们哪一项参考了谁），items = 项目 / 作者（作者名照来源原样，来源没写作者的只写项目名） */
    record Section(String title, List<String> items) {}

    static final List<Section> ALL = List.of(
            // 珍珠炮随机三档爆开与一次性竿：数据包 UnstableSMP Null Technology 1.21.4 的 pearl_orbital（design/pearl_crew.md §7）
            new Section("珍珠炮", List.of("B站 Elenisil-星辰月（UnstableSMP Null Technology 数据包）")),
            new Section("凋零轨道炮", List.of("B站 Elenisil-星辰月")),
            new Section("kit", List.of("许许多多制作 kit 的网友（经多手转载，不一一列出；需要加入感谢名单请联系作者）")));

    /** 面板按钮的说明行 */
    static String[] lines() {
        List<String> out = new ArrayList<>();
        for (Section s : ALL) {
            out.add(s.title() + "：");
            for (String item : s.items()) out.add("  " + item);
        }
        return out.toArray(String[]::new);
    }

    /** 点击：在聊天栏列出 */
    static void tell(ServerPlayer player) {
        player.displayClientMessage(Component.literal("鸣谢").withStyle(ChatFormatting.GOLD), false);
        for (String line : lines()) player.displayClientMessage(Component.literal(line).withStyle(ChatFormatting.GRAY), false);
    }
}
