package io.github.noncontextual.playerecho.unit;

/** 出身（generation_1206 §0 第 2 条、G1.2）：生成时从卡写死，Kit / 补给 / 皮肤 / 行为只看它；效忠另在 UnitMembership */
public record Origin(String faction, String era) {
    public Origin {
        java.util.Objects.requireNonNull(faction, "faction");
        java.util.Objects.requireNonNull(era, "era");
    }
}
