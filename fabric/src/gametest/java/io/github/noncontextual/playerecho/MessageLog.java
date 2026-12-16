package io.github.noncontextual.playerecho;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** AC-CMD-42 的测试钩子：跟踪一名玩家收到的消息（正文、是否 overlay、服务端 tick） */
public final class MessageLog {
    private MessageLog() {}

    public record Msg(String text, boolean overlay, long tick) {}

    static String tracked;
    static final List<Msg> MSGS = new ArrayList<>();

    public static void record(ServerPlayer p, Component t, boolean overlay) {
        if (tracked != null && tracked.equals(p.getName().getString())) MSGS.add(new Msg(t.getString(), overlay, p.level().getServer().getTickCount()));
    }

    static void track(String name) {
        tracked = name;
        MSGS.clear();
    }

    public static boolean tracking(String name) { return name.equals(tracked); }

    static void stop() {
        tracked = null;
    }
}
