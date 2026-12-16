package io.github.noncontextual.playerecho.brain.core;

/** 技能出现的用途（§2.3）；JSON 里写小驼峰，如 webSelf */
public enum Purpose {
    ATTACK,
    /** ENGAGE 内不出手的换位 */
    ENGAGE,
    /** ENGAGE 内抢高接锤 */
    HEIGHT,
    APPROACH, CHASE, TRAVEL,
    ESCAPE, WEB_SELF, WEB_ENEMY,
    HEAL, GAP, FEED, BUFF,
    ASCEND, DESCEND, STRIKE, FOLLOWUP;
}
