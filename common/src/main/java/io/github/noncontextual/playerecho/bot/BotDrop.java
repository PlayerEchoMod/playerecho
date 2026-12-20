package io.github.noncontextual.playerecho.bot;

/** Bot 掉在地上的物品（BotDropMixin）；标记不进存档，区块重载后按原版跑 */
public interface BotDrop {
    void fakesoldiers$botDrop();
}
