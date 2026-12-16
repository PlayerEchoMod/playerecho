package io.github.noncontextual.playerecho;

/** Semantic-test scope only; observes requests without blocking, redirecting, or adding tickets. */
public final class LoadedBreakProbe {
    private static Object manager;
    private static Thread thread;
    private static int creates;
    private LoadedBreakProbe() {}
    public static void begin(Object owner){if(manager!=null)throw new IllegalStateException("nested break query probe");manager=owner;thread=Thread.currentThread();creates=0;}
    public static void requested(Object owner,boolean create){if(create&&owner==manager&&Thread.currentThread()==thread)creates++;}
    public static int end(){int n=creates;manager=null;thread=null;creates=0;return n;}
}
