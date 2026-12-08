package io.aigoodle.telemetry.api;

import java.util.Map;

public interface ObservationRun extends AutoCloseable {
    ObservationRun NOOP = new ObservationRun() {
        public TraceContext context() {
            return ObservationContext.current();
        }

        public void inputs(Map<String, Object> v) {}

        public void outputs(Map<String, Object> v) {}

        public void metadata(Map<String, Object> v) {}

        public void event(String n, Map<String, Object> v) {}

        public void end(String s, String e) {}

        public void close() {}
    };

    default void parameters(Map<String, Object> values) {}

    TraceContext context();

    void inputs(Map<String, Object> inputs);

    void outputs(Map<String, Object> outputs);

    void metadata(Map<String, Object> metadata);

    void event(String name, Map<String, Object> data);

    void end(String status, String error);

    default void success() {
        end("success", null);
    }

    default void failure(Throwable error) {
        end("error", error == null ? "Unknown error" : error.toString());
    }

    default void cancel(String reason) {
        end("cancelled", reason);
    }

    default void close() {
        success();
    }
}
