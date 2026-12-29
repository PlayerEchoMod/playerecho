package io.github.noncontextual.playerecho.brain.control.route;

/** 手段与组合（组合 = 作者录像里出现过的固定清单，Combos）；与 {@link MeansFamily} 同为共用值类型，{@link Means} 只留接口 */
public enum MeansKind {
    WALK(MeansFamily.WALK), LUNGE(MeansFamily.WALK), EDIT_PATH(MeansFamily.BUILD), DIG(MeansFamily.DIG), PEARL(MeansFamily.PEARL), WIND_PEARL(MeansFamily.PEARL), ELYTRA(MeansFamily.ELYTRA),
    WIND_GLIDE(MeansFamily.ELYTRA), BUILD_GLIDE(MeansFamily.ELYTRA), WIND_JUMP(MeansFamily.WIND), WATER_BUCKET(MeansFamily.BUCKET),
    GATE(MeansFamily.GATE);
    public final MeansFamily family;

    MeansKind(MeansFamily f) {
        family = f;
    }
}
