package io.github.noncontextual.playerecho.brain.control.route;

/** 手段族（movement_fit_o11 §2.7 修订 M3：先选族、再选族内变体）。M1 参数、M2 手段、M3 打分、M6 原语共用的值类型，单独一个文件免得它们为一个枚举互相依赖 */
public enum MeansFamily { WALK, BUILD, DIG, PEARL, WIND, ELYTRA, BUCKET, SWIM, GATE }
