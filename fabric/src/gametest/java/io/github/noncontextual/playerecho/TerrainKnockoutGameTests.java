package io.github.noncontextual.playerecho;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * O11 阶段 C（docs/research/o11_stage_c_1120.md）：录像地形 × 压力板全表，只量不判。生成：tools/replay/gen_terrain_ko_tests.py（别手改）。
 * ko = 跟随驱动、首领从头站在终点（兵自己的大脑选手段）；mv = moveTo 驱动（只有走 / 搭 / 挖）。换兵用 -PgtSalt。
 */
public class TerrainKnockoutGameTests {
    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 536786960L, "ac_terrain_ko_t01_full", 1, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2025194795L, "ac_terrain_ko_t01_no_blocks", 1, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2076844633L, "ac_terrain_ko_t01_no_pearl", 1, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 333639619L, "ac_terrain_ko_t01_no_wind", 1, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1628524661L, "ac_terrain_ko_t01_no_elytra", 1, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1365550837L, "ac_terrain_ko_t01_no_bucket", 1, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 840989661L, "ac_terrain_ko_t01_no_tools", 1, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t01_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 601427748L, "ac_terrain_ko_t01_empty", 1, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 426429118L, "ac_terrain_ko_t02_full", 2, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1632920362L, "ac_terrain_ko_t02_no_blocks", 2, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 285055322L, "ac_terrain_ko_t02_no_pearl", 2, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 711971590L, "ac_terrain_ko_t02_no_wind", 2, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2029205108L, "ac_terrain_ko_t02_no_elytra", 2, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1216790772L, "ac_terrain_ko_t02_no_bucket", 2, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1494728926L, "ac_terrain_ko_t02_no_tools", 2, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t02_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 305206713L, "ac_terrain_ko_t02_empty", 2, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1379277083L, "ac_terrain_ko_t03_full", 3, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 551206122L, "ac_terrain_ko_t03_no_blocks", 3, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2134897252L, "ac_terrain_ko_t03_no_pearl", 3, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1024771909L, "ac_terrain_ko_t03_no_wind", 3, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 964553140L, "ac_terrain_ko_t03_no_elytra", 3, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 151527220L, "ac_terrain_ko_t03_no_bucket", 3, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 919972832L, "ac_terrain_ko_t03_no_tools", 3, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t03_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 877010445L, "ac_terrain_ko_t03_empty", 3, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1328753059L, "ac_terrain_ko_t04_full", 4, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 165783913L, "ac_terrain_ko_t04_no_blocks", 4, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 501475613L, "ac_terrain_ko_t04_no_pearl", 4, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1500883596L, "ac_terrain_ko_t04_no_wind", 4, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 273087543L, "ac_terrain_ko_t04_no_elytra", 4, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 540215991L, "ac_terrain_ko_t04_no_bucket", 4, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1409921177L, "ac_terrain_ko_t04_no_tools", 4, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_a", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t04_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1910579331L, "ac_terrain_ko_t04_empty", 4, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 74447366L, "ac_terrain_ko_t05_full", 5, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1215264425L, "ac_terrain_ko_t05_no_blocks", 5, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1914798627L, "ac_terrain_ko_t05_no_pearl", 5, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1309589199L, "ac_terrain_ko_t05_no_wind", 5, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1372070903L, "ac_terrain_ko_t05_no_elytra", 5, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1639830903L, "ac_terrain_ko_t05_no_bucket", 5, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1003215783L, "ac_terrain_ko_t05_no_tools", 5, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t05_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1469459255L, "ac_terrain_ko_t05_empty", 5, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 50038952L, "ac_terrain_ko_t06_full", 6, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1368199336L, "ac_terrain_ko_t06_no_blocks", 6, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 420886816L, "ac_terrain_ko_t06_no_pearl", 6, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2005107210L, "ac_terrain_ko_t06_no_wind", 6, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1210729974L, "ac_terrain_ko_t06_no_elytra", 6, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2019537782L, "ac_terrain_ko_t06_no_bucket", 6, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1358717092L, "ac_terrain_ko_t06_no_tools", 6, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t06_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1719546282L, "ac_terrain_ko_t06_empty", 6, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1235704589L, "ac_terrain_ko_t07_full", 7, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 268685160L, "ac_terrain_ko_t07_no_blocks", 7, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1993626142L, "ac_terrain_ko_t07_no_pearl", 7, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1626904137L, "ac_terrain_ko_t07_no_wind", 7, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 161782326L, "ac_terrain_ko_t07_no_elytra", 7, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 970026166L, "ac_terrain_ko_t07_no_bucket", 7, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1061030810L, "ac_terrain_ko_t07_no_tools", 7, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_b", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t07_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1074346526L, "ac_terrain_ko_t07_empty", 7, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 955378136L, "ac_terrain_ko_t08_full", 8, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 66796462L, "ac_terrain_ko_t08_no_blocks", 8, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 132057491L, "ac_terrain_ko_t08_no_pearl", 8, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1061247384L, "ac_terrain_ko_t08_no_wind", 8, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 442265328L, "ac_terrain_ko_t08_no_elytra", 8, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 707369072L, "ac_terrain_ko_t08_no_bucket", 8, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1312116759L, "ac_terrain_ko_t08_no_tools", 8, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t08_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 910248695L, "ac_terrain_ko_t08_empty", 8, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1940732541L, "ac_terrain_ko_t09_full", 9, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1115022446L, "ac_terrain_ko_t09_no_blocks", 9, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1746756269L, "ac_terrain_ko_t09_no_pearl", 9, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 674909659L, "ac_terrain_ko_t09_no_wind", 9, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1540534576L, "ac_terrain_ko_t09_no_elytra", 9, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1806124976L, "ac_terrain_ko_t09_no_bucket", 9, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 569850665L, "ac_terrain_ko_t09_no_tools", 9, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t09_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 271991107L, "ac_terrain_ko_t09_empty", 9, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1926586369L, "ac_terrain_ko_t10_full", 10, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 580753028L, "ac_terrain_ko_t10_no_blocks", 10, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1434883751L, "ac_terrain_ko_t10_no_pearl", 10, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1801162942L, "ac_terrain_ko_t10_no_wind", 10, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 993706970L, "ac_terrain_ko_t10_no_elytra", 10, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 189740378L, "ac_terrain_ko_t10_no_bucket", 10, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 476892963L, "ac_terrain_ko_t10_no_tools", 10, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_c", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t10_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1224999950L, "ac_terrain_ko_t10_empty", 10, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 965325732L, "ac_terrain_ko_t11_full", 11, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1662208324L, "ac_terrain_ko_t11_no_blocks", 11, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 977599897L, "ac_terrain_ko_t11_no_pearl", 11, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2082505981L, "ac_terrain_ko_t11_no_wind", 11, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2058624026L, "ac_terrain_ko_t11_no_elytra", 11, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1254222490L, "ac_terrain_ko_t11_no_bucket", 11, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1940825117L, "ac_terrain_ko_t11_no_tools", 11, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t11_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1869811642L, "ac_terrain_ko_t11_empty", 11, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t12_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1058914570L, "ac_terrain_ko_t12_full", 12, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t12_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1666611739L, "ac_terrain_ko_t12_no_elytra", 12, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t12_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1587221799L, "ac_terrain_ko_t12_empty", 12, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1950421679L, "ac_terrain_ko_t13_full", 13, "full", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_no_blocks(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 998240389L, "ac_terrain_ko_t13_no_blocks", 13, "no_blocks", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_no_pearl(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1051798948L, "ac_terrain_ko_t13_no_pearl", 13, "no_pearl", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_no_wind(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1389800571L, "ac_terrain_ko_t13_no_wind", 13, "no_wind", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_no_elytra(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 584623579L, "ac_terrain_ko_t13_no_elytra", 13, "no_elytra", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_no_bucket(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 313348955L, "ac_terrain_ko_t13_no_bucket", 13, "no_bucket", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2002482208L, "ac_terrain_ko_t13_no_tools", 13, "no_tools", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_ko_d", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2100)
    public void ac_terrain_ko_t13_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2028740243L, "ac_terrain_ko_t13_empty", 13, "empty", true, true);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t01_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 753981553L, "ac_terrain_mv_t01_full", 1, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t01_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1480485891L, "ac_terrain_mv_t01_no_tools", 1, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t01_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 425676938L, "ac_terrain_mv_t01_empty", 1, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t02_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 711240415L, "ac_terrain_mv_t02_full", 2, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t02_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 856282880L, "ac_terrain_mv_t02_no_tools", 2, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t02_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 683100695L, "ac_terrain_mv_t02_empty", 2, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t03_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1631091066L, "ac_terrain_mv_t03_full", 3, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t03_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1556855870L, "ac_terrain_mv_t03_no_tools", 3, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t03_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 247480739L, "ac_terrain_mv_t03_empty", 3, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t04_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2084391362L, "ac_terrain_mv_t04_full", 4, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t04_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1041737543L, "ac_terrain_mv_t04_no_tools", 4, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t04_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1265073965L, "ac_terrain_mv_t04_empty", 4, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t05_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 929143399L, "ac_terrain_mv_t05_full", 5, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t05_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1372966009L, "ac_terrain_mv_t05_no_tools", 5, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t05_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1829794969L, "ac_terrain_mv_t05_empty", 5, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t06_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 838199497L, "ac_terrain_mv_t06_full", 6, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t06_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 987920250L, "ac_terrain_mv_t06_no_tools", 6, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t06_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1559784964L, "ac_terrain_mv_t06_empty", 6, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t07_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2057911148L, "ac_terrain_mv_t07_full", 7, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t07_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1428167748L, "ac_terrain_mv_t07_no_tools", 7, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t07_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 2056218032L, "ac_terrain_mv_t07_empty", 7, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t08_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 201296313L, "ac_terrain_mv_t08_full", 8, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t08_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 606816201L, "ac_terrain_mv_t08_no_tools", 8, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t08_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 214373721L, "ac_terrain_mv_t08_empty", 8, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t09_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1084447260L, "ac_terrain_mv_t09_full", 9, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t09_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1273572599L, "ac_terrain_mv_t09_no_tools", 9, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t09_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 716185325L, "ac_terrain_mv_t09_empty", 9, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t10_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1104871520L, "ac_terrain_mv_t10_full", 10, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t10_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1987238141L, "ac_terrain_mv_t10_no_tools", 10, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t10_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1937922976L, "ac_terrain_mv_t10_empty", 10, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t11_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 176673733L, "ac_terrain_mv_t11_full", 11, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t11_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 431010755L, "ac_terrain_mv_t11_no_tools", 11, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t11_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1442140180L, "ac_terrain_mv_t11_empty", 11, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t12_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 202613099L, "ac_terrain_mv_t12_full", 12, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t12_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1921452224L, "ac_terrain_mv_t12_no_tools", 12, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t12_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1679641225L, "ac_terrain_mv_t12_empty", 12, "empty", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t13_full(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1196389070L, "ac_terrain_mv_t13_full", 13, "full", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t13_no_tools(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 491086846L, "ac_terrain_mv_t13_no_tools", 13, "no_tools", false, false);
    }

    @GameTest(environment = "fakesoldiers-gametest:ac_terrain_mv", structure = "fakesoldiers-gametest:arena_tall", maxTicks = 2000)
    public void ac_terrain_mv_t13_empty(GameTestHelper ctx) {
        TerrainRunGameTests.run(ctx, 1114259773L, "ac_terrain_mv_t13_empty", 13, "empty", false, false);
    }
}
