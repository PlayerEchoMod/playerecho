package io.github.noncontextual.playerecho.army;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 末尾 @编队 不悄悄丢（TemplateCommands.scopedArgs） */
class ScopedArgsTest {
    private static LeaderDispatcher.Action a(String path, String sel, String... args) {
        return new LeaderDispatcher.Action("null", path, List.of(args), sel);
    }

    @Test
    void positionalSquadGoesBackIntoArgs() {
        assertEquals(List.of("deploy", "1"), TemplateCommands.scopedArgs(a("faction", "1", "deploy")));
        assertEquals(List.of("stage", "fill", "7"), TemplateCommands.scopedArgs(a("faction", "7", "stage", "fill")));
        assertEquals(List.of("cancel", "1,3"), TemplateCommands.scopedArgs(a("ceremony", "1,3", "cancel")));
        assertEquals(List.of("action", "splash", "1"), TemplateCommands.scopedArgs(a("ceremony", "1", "action", "splash")));
        assertEquals(List.of("gate", "dest", "track", "Steve", "attack", "1"), TemplateCommands.scopedArgs(a("faction", "1", "gate", "dest", "track", "Steve", "attack")));
    }

    @Test
    void commandsThatIgnoreSquadsRefuseOne() {
        assertNull(TemplateCommands.scopedArgs(a("faction", "1", "pause", "on")));
        assertNull(TemplateCommands.scopedArgs(a("faction", "1", "deploy", "2")));
        assertNull(TemplateCommands.scopedArgs(a("disband", "1", "2")));
    }

    @Test
    void selectorReadersAndNoSelectorUntouched() {
        assertEquals(List.of("attack", "end"), TemplateCommands.scopedArgs(a("order", "1", "attack", "end")));
        assertEquals(List.of("deploy"), TemplateCommands.scopedArgs(a("faction", null, "deploy")));
    }
}
