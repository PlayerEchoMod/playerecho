package io.github.noncontextual.playerecho.brain.core;

/** 仲裁优先级（§5.2）：先比 band，再比 subPriority，最后比注册顺序。STRIKE（mace063）：锤兵空中出锤反射，在落地保护（ESCAPE）之上 */
public enum Band {
    REFLEX(100), STRIKE(95), ESCAPE(90), COMMAND(70), MAIN(50), PARALLEL(30), BASELINE(10);

    public final int value;

    Band(int value) {
        this.value = value;
    }
}
