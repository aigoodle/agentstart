package io.aigoodle.plugin.video;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.model.provider.ModelEndpoint;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/** Only bounded identifiers and input shape cross from the submitting thread to the poller. */
record VideoTaskTrace(String traceId, String runId, String nodeId, String model, String operation,
                      boolean promptUrlWithoutFrame) {
    private static final Pattern URL = Pattern.compile("https?://", Pattern.CASE_INSENSITIVE);
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_.:-]{1,255}");

    static VideoTaskTrace capture(ConnectorExecutionContext identity, ModelEndpoint endpoint,
                                  String prompt, boolean frame, boolean speaking) {
        String trace = Objects.toString(MDC.get("agentTraceId"), MDC.get("traceId"));
        return new VideoTaskTrace(safe(trace), safe(identity.runId()), safe(identity.nodeId()),
                safe(endpoint.getModelName()), speaking ? "DIGITAL_HUMAN" : frame ? "IMAGE_TO_VIDEO" : "TEXT_TO_VIDEO",
                !frame && !speaking && URL.matcher(prompt).find());
    }

    static String safe(String id) {
        return id != null && ID.matcher(id).matches() ? id : "-";
    }

    /** Poll workers are reused across tenants. Restore every key, including previously absent ones. */
    static final class Scope implements AutoCloseable {
        private final Map<String, String> previous = MDC.getCopyOfContextMap();

        void bind(VideoTaskTrace trace) {
            if (trace == null) return; // Tasks submitted before tracing was enabled.
            MDC.put("agentTraceId", safe(trace.traceId()));
            MDC.put("workflowRunId", safe(trace.runId()));
            MDC.put("agentNodeId", safe(trace.nodeId()));
        }

        @Override public void close() {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    /** Exception messages may contain entire HTTP bodies, local paths and signed URLs. */
    static String cause(Throwable failure) {
        String code = failure instanceof PlatformException p ? safe(p.getCode()) : "-";
        Throwable root = failure;
        for (int i = 0; i < 8 && root.getCause() != null; ++i) root = root.getCause();
        var stack = root.getStackTrace();
        String location = stack.length == 0 ? "-" : stack[0].getClassName() + "."
                + stack[0].getMethodName() + ":" + stack[0].getLineNumber();
        return code + "/" + root.getClass().getSimpleName() + "@" + location;
    }
}
