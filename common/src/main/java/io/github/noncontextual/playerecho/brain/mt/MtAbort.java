package io.github.noncontextual.playerecho.brain.mt;

/** 内核读到预备阶段没准备好的东西（没解析的区块、要现建的方块实体）：这一次算未命中，消费点现算。不带栈，抛得起 */
public final class MtAbort extends RuntimeException {
    public MtAbort(String why) {
        super(why, null, false, false);
    }
}
