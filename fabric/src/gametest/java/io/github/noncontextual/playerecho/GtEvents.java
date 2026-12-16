package io.github.noncontextual.playerecho;

import io.github.noncontextual.playerecho.army.LeaderDispatcher.Action;
import java.util.ArrayList;
import java.util.List;

public final class GtEvents {
    private GtEvents() {}

    public static boolean logging, notifyLogging;
    public static final List<String> notifications = new ArrayList<>();
    public static final List<String> LOG = new ArrayList<>();
    public static int authCalls, played, lastRecipients;

    public static void record(Action action) {
        if (!logging) return;
        StringBuilder line = new StringBuilder(action.faction() == null ? "-" : action.faction()).append(' ').append(action.path());
        for (String arg : action.args()) line.append(' ').append(arg);
        if (action.selector() != null) line.append(" @").append(action.selector());
        LOG.add(line.toString());
    }
}
