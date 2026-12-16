package io.github.noncontextual.playerecho.deploy;

/** 「出兵进行中」唯一判断，按军队（DEP1206 B1；deploy_1206 草稿 v1「占用」） */
public final class DeployBusy {
    private DeployBusy() {}

    /** 这支军队此刻正在送兵的那一种出兵；没有为 null。只看送兵那一段：已落地等现身的批次不算（兵另由 DeploymentClaims 占着） */
    public static String problem(String army) {
        if (GateBatches.sending(army)) return "地狱门出兵正在进行，请等本批送完";
        if (PearlDeployment.sending(army)) return "珍珠投送正在进行，请等本批发射完成";
        if (StealthDeployment.transporting(army)) return "隐身投送正在进行，请等本批落地";
        if (GlideCall.any(army)) return "号角召来正在进行，请等本次召来结束";
        return null;
    }
}
