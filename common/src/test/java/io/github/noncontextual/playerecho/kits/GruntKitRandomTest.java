package io.github.noncontextual.playerecho.kits;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.data.Choice;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** LAW 杂兵默认绑 preset:grunt（kit_random.json bindings）：固定种子下每人一身不同的杂牌装备，材质只在许可范围内，格位不变 */
class GruntKitRandomTest {
    static final String GRUNT = "troop:law_grunt.lettuce";

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    /** 这套 kit 的底稿（不经开服解码：只取物品 id 与数量） */
    static List<ItemStack> base() {
        var items = new ArrayList<>(Collections.nCopies(Kits.SIZE, ItemStack.EMPTY));
        for (var r : KitFiles.items(GRUNT)) if (!r.boxed()) items.set(r.slot(), new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(r.id())), r.count()));
        return items;
    }

    static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    @Test void gruntIsBoundByDefaultAndPlayerBindingWins() {
        assertEquals("preset:grunt", KitRandom.binding(new JsonObject(), GRUNT));
        JsonObject root = JsonParser.parseString("{\"kitRandom\":{\"" + GRUNT + "\":\"preset:none\"}}").getAsJsonObject();
        assertTrue(KitRandom.changes(root, GRUNT).isEmpty());
        assertNull(KitRandom.binding(new JsonObject(), "troop:law_lawman.lettuce"));
    }

    @Test void fixedSeedsGiveVariedValidLoadouts() throws Exception {
        List<ItemStack> base = base();
        JsonObject changes = KitRandom.changes(new JsonObject(), GRUNT);
        Set<String> looks = new HashSet<>();
        // 染色看 ItemTags.DYEABLE，标签要开服才绑定，单测里不染；染色概率在 kit_random.json
        boolean worn = false, junk = false;
        String armor = "minecraft:(leather|chainmail|iron|golden)_", tool = "minecraft:(wooden|stone|iron)_";
        for (long seed = 1; seed <= 20; seed++) {
            var out = KitRandom.apply(null, changes, null, Set.of(), base, Rng.of(new java.util.Random(seed)));
            assertEquals(base.size(), out.size());
            StringBuilder look = new StringBuilder();
            for (int i = 0; i < out.size(); i++) {
                ItemStack was = base.get(i), now = out.get(i);
                String id = id(now);
                if (was.isEmpty()) {
                    if (now.isEmpty()) continue;
                    assertTrue(i >= 9 && i < 36, "junk only in the main area: " + i);
                    assertTrue(Choice.parse(KitRandom.defaults("junk.kinds")).labels().contains(id), id);
                    junk = true;
                    continue;
                }
                assertFalse(now.isEmpty(), "slot " + i + " kept");
                String wasId = id(was);
                if (wasId.matches(".*_(sword|axe|pickaxe)")) assertTrue(id.matches(tool + wasId.substring(wasId.lastIndexOf('_') + 1)), wasId + " -> " + id);
                else if (wasId.matches(".*_(helmet|chestplate|leggings|boots)")) assertTrue(id.matches(armor + wasId.substring(wasId.lastIndexOf('_') + 1)), wasId + " -> " + id);
                else if (was.is(net.minecraft.world.item.Items.SHIELD)) assertTrue(now.is(net.minecraft.world.item.Items.SHIELD));
                else if (Choice.parse(KitRandom.defaults("replace.blocks")).labels().contains(wasId)) assertTrue(Choice.parse(KitRandom.defaults("replace.blocks")).labels().contains(id), wasId + " -> " + id);
                else if (was.has(DataComponents.FOOD)) assertNotNull(now.get(DataComponents.FOOD), "slot " + i + " stays food: " + id);
                else assertEquals(wasId, id, "slot " + i);
                assertTrue(now.getEnchantments().isEmpty(), "no enchant: " + id);
                worn |= now.isDamageableItem() && now.getDamageValue() > 0;
                look.append(id).append(' ');
            }
            looks.add(look.toString());
        }
        assertTrue(looks.size() >= 15, "20 seeds, " + looks.size() + " different loadouts");
        assertTrue(worn && junk, "worn " + worn + " junk " + junk);
    }
}
