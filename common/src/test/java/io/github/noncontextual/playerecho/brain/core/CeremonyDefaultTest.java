package io.github.noncontextual.playerecho.brain.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** W5 P1-IW（W5.md「W5 P1」）：记着朝某玩家、朝向却是不管的仪态仍算默认；IdleWatch 只按生效的设置豁免 */
class CeremonyDefaultTest {
    @Test
    void aRememberedFacePlayerWithoutFacingPlayerIsDefault() {
        // 11-23 实机 config-scope.json 的 leaderOrders.null.ceremonies 每个编队都是这一条
        Ceremony k = Ceremony.read(JsonParser.parseString("{\"facePlayer\":\"00000000-0000-4000-8000-000000000001\",\"facePlayerName\":\"Steve\"}"));
        assertNotEquals(Ceremony.DEFAULT, k, "record equality sees the remembered player");
        assertTrue(k.isDefault());
        assertFalse(k.withFacing(Ceremony.Facing.PLAYER).isDefault(), "facing the remembered player is in effect");
        assertTrue(Ceremony.DEFAULT.withFaceBlock(new Ceremony.Block(1, 2, 3)).isDefault());
        assertFalse(Ceremony.DEFAULT.withFaceBlock(new Ceremony.Block(1, 2, 3)).withFacing(Ceremony.Facing.BLOCK).isDefault());
    }

    @Test
    void anyOtherSettingIsNotDefault() {
        assertTrue(Ceremony.DEFAULT.isDefault());
        assertFalse(Ceremony.DEFAULT.withCrouch(Ceremony.Crouch.HOLD).isDefault());
        assertFalse(Ceremony.DEFAULT.withPitch(30).isDefault());
        assertFalse(Ceremony.DEFAULT.withFacing(Ceremony.Facing.LEADER).isDefault());
        assertFalse(Ceremony.DEFAULT.withFormation(Ceremony.Formation.LINE).isDefault());
        assertFalse(Ceremony.DEFAULT.withSpacing(4).isDefault());
    }
}
