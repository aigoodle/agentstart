package io.aigoodle.telemetry.api;

import java.util.concurrent.Callable;

public final class ObservationContext implements AutoCloseable {
    private static final ThreadLocal<TraceContext> CURRENT = new ThreadLocal<>();
    private final TraceContext previous;

    private ObservationContext(TraceContext context) {
        previous = CURRENT.get();
        if (context == null) CURRENT.remove();
        else CURRENT.set(context);
    }

    public static ObservationContext open(TraceContext context) {
        return new ObservationContext(context);
    }

    public static TraceContext current() {
        return CURRENT.get();
    }

    public static Runnable wrap(Runnable task) {
        TraceContext captured = current();
        return () -> {
            try (var scope = open(captured)) {
                task.run();
            }
        };
    }

    public static <T> Callable<T> wrap(Callable<T> task) {
        TraceContext captured = current();
        return () -> {
            try (var scope = open(captured)) {
                return task.call();
            }
        };
    }

    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
