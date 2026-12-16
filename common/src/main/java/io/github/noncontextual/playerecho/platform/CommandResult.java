package io.github.noncontextual.playerecho.platform;

/** chat = 玩家主动要求的输出（status），进聊天栏；其余回执进动作栏 */
public record CommandResult(boolean ok, String text, boolean chat) {
    public static CommandResult ok(String t) {
        return new CommandResult(true, t, false);
    }

    public static CommandResult no(String t) {
        return new CommandResult(false, t, false);
    }
}
