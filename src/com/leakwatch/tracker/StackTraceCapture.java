package com.leakwatch.tracker;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Captures allocation call-stack context using JDK {@link StackWalker},
 * with a {@link Throwable} stack-trace fallback if needed.
 */
public final class StackTraceCapture {

    private static final StackWalker WALKER =
            StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private StackTraceCapture() {
    }

    /**
     * Captures the current call stack, skipping internal LeakWatch tracker frames.
     *
     * @param maxDepth maximum number of stack frames to capture
     * @return formatted multi-line stack trace string
     */
    public static String capture(int maxDepth) {
        try {
            List<String> frames = WALKER.walk(stream -> stream
                    .filter(frame -> !isInternalFrame(frame.getClassName()))
                    .limit(maxDepth)
                    .map(frame -> frame.getClassName() + "." + frame.getMethodName()
                            + "(" + safeFileName(frame.getFileName()) + ":" + frame.getLineNumber() + ")")
                    .collect(Collectors.toList()));

            if (!frames.isEmpty()) {
                return String.join("\n", frames);
            }
        } catch (Throwable ignored) {
            // Fall back to Throwable stack trace capture below
        }
        return captureViaThrowable(maxDepth);
    }

    private static String captureViaThrowable(int maxDepth) {
        StackTraceElement[] elements = new Throwable().getStackTrace();
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (StackTraceElement el : elements) {
            if (isInternalFrame(el.getClassName())) {
                continue;
            }
            if (count > 0) {
                sb.append('\n');
            }
            sb.append(el.getClassName())
                    .append('.')
                    .append(el.getMethodName())
                    .append('(')
                    .append(safeFileName(el.getFileName()))
                    .append(':')
                    .append(el.getLineNumber())
                    .append(')');
            count++;
            if (count >= maxDepth) {
                break;
            }
        }
        return sb.length() == 0 ? "<unknown-stack>" : sb.toString();
    }

    private static boolean isInternalFrame(String className) {
        return className.startsWith("com.leakwatch.tracker.")
                || className.startsWith("java.lang.StackWalker");
    }

    private static String safeFileName(String fileName) {
        return fileName != null ? fileName : "UnknownSource";
    }
}
