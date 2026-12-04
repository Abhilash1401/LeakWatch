package com.leakwatch.agent;

import java.lang.instrument.Instrumentation;

/**
 * Optional Java Instrumentation Agent for LeakWatch.
 * <p>
 * Supports both startup attachment ({@code -javaagent:leakwatch-agent.jar}) via
 * {@link #premain(String, Instrumentation)} and dynamic runtime attachment via
 * {@link #agentmain(String, Instrumentation)}.
 * <p>
 * When attached, {@link Instrumentation#getObjectSize(Object)} is used to obtain
 * accurate shallow object sizes. When running without the agent, LeakWatch
 * automatically falls back to pure-Java size estimation.
 */
public final class LeakWatchAgent {

    private static volatile Instrumentation instrumentation;
    private static volatile String agentArgs;

    private LeakWatchAgent() {
    }

    /**
     * JVM startup agent entry point.
     *
     * @param args agent arguments
     * @param inst instrumentation handle provided by the JVM
     */
    public static void premain(String args, Instrumentation inst) {
        agentArgs = args;
        instrumentation = inst;
    }

    /**
     * Dynamic attach agent entry point.
     *
     * @param args agent arguments
     * @param inst instrumentation handle provided by the JVM
     */
    public static void agentmain(String args, Instrumentation inst) {
        agentArgs = args;
        instrumentation = inst;
    }

    /**
     * @return {@code true} if the LeakWatch Java agent is currently attached
     */
    public static boolean isAgentAttached() {
        return instrumentation != null;
    }

    /**
     * @return optional agent arguments passed at attach time, or {@code null}
     */
    public static String getAgentArgs() {
        return agentArgs;
    }

    /**
     * Returns the shallow size of an object using {@link Instrumentation#getObjectSize(Object)}
     * if the agent is attached, or {@code -1} if unavailable.
     *
     * @param target object to measure
     * @return shallow size in bytes, or {@code -1} if agent is not attached
     */
    public static long getShallowObjectSize(Object target) {
        Instrumentation inst = instrumentation;
        if (inst != null && target != null) {
            try {
                return inst.getObjectSize(target);
            } catch (Exception ignored) {
                return -1L;
            }
        }
        return -1L;
    }
}
