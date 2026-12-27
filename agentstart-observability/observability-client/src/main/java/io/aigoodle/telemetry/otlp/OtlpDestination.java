package io.aigoodle.telemetry.otlp;

import io.aigoodle.telemetry.api.RunData;
import io.opentelemetry.proto.trace.v1.Span;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.*;

/** Only the destination adapter knows vendor-specific routing headers and attribute names. */
class OtlpDestination {
    final OtlpProperties.Target config;
    final URI endpoint;

    static OtlpDestination of(OtlpProperties.Target target) {
        return switch (target.kind("")) {
            case OTLP -> new OtlpDestination(target);
            case LANGSMITH -> new LangSmith(target);
            default -> throw new IllegalArgumentException("Expected a third-party OTLP target");
        };
    }

    private OtlpDestination(OtlpProperties.Target config) {
        this.config = config;
        try {
            endpoint = URI.create(config.tracesEndpoint());
            if (endpoint.getHost() == null
                    || !Set.of("https", "http").contains(endpoint.getScheme())
                    || endpoint.getUserInfo() != null
                    || endpoint.getRawFragment() != null
                    || endpoint.getQuery() != null) throw new IllegalArgumentException();
            if ("http".equals(endpoint.getScheme())
                    && !Set.of("localhost", "127.0.0.1", "[::1]").contains(endpoint.getHost())
                    && (config.type() == OtlpProperties.Type.LANGSMITH
                            || !config.headers().isEmpty()
                            || config.capture(false))) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException(
                    "Configure a full OTLP traces-endpoint. Use HTTPS for credentials or content.");
        }
    }

    HttpRequest.Builder request() {
        var builder = HttpRequest.newBuilder(endpoint);
        try {
            config.headers().forEach(builder::setHeader);
            addHeaders(builder);
            return builder.setHeader("Content-Type", "application/x-protobuf")
                    .setHeader("Accept", "application/x-protobuf");
        } catch (IllegalArgumentException invalid) {
            // JDK header validation errors may contain the rejected credential.
            throw new IllegalArgumentException("Invalid OTLP authentication or headers");
        }
    }

    void addHeaders(HttpRequest.Builder request) {}

    void decorate(Span.Builder span, RunData run) {}

    private static final class LangSmith extends OtlpDestination {
        LangSmith(OtlpProperties.Target target) {
            super(target);
            if (!present(target.apiKey())) throw new IllegalArgumentException("Missing LangSmith API key");
            boolean route = present(target.agentId());
            if (route != present(target.agentEnvironment())
                    || (route && present(target.project()))
                    || (route
                            && (!target.agentId().matches("[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?")
                                    || !Set.of("local", "development", "staging", "production")
                                            .contains(target.agentEnvironment()))))
                throw new IllegalArgumentException("Set LangSmith project or paired agent-id and agent-environment");
            if (target.headers().keySet().stream()
                    .map(s -> s.toLowerCase(Locale.ROOT))
                    .anyMatch(
                            Set.of(
                                    "langsmith-project",
                                    "langsmith-agent-id",
                                    "langsmith-agent-environment",
                                    "x-api-key")::contains))
                throw new IllegalArgumentException("Use dedicated LangSmith properties for routing and API key");
        }

        private static boolean present(String value) {
            return value != null && !value.isBlank();
        }

        @Override
        void addHeaders(HttpRequest.Builder request) {
            request.setHeader("x-api-key", config.apiKey());
            if (present(config.project())) request.setHeader("Langsmith-Project", config.project());
            if (present(config.agentId()))
                request.setHeader("Langsmith-Agent-Id", config.agentId())
                        .setHeader("Langsmith-Agent-Environment", config.agentEnvironment());
        }

        @Override
        void decorate(Span.Builder span, RunData run) {
            var metadata = run.metadata();
            OtlpSpans.put(span, "langsmith.span.kind", run.runType().name());
            OtlpSpans.put(span, "langsmith.trace.id", run.traceId());
            OtlpSpans.put(span, "langsmith.span.id", run.id());
            OtlpSpans.put(span, "langsmith.span.parent_id", run.parentRunId());
            OtlpSpans.put(span, "langsmith.span.dotted_order", run.dottedOrder());
            OtlpSpans.put(span, "langsmith.metadata.thread_id", metadata.get("conversation_id"));
            OtlpSpans.put(span, "gen_ai.system", metadata.get("provider"));
            if (run.status().equals("cancelled")) OtlpSpans.put(span, "langsmith.metadata.ls_run_status", "cancelled");
            if (Set.of("paused", "waiting").contains(run.status()))
                OtlpSpans.put(span, "langsmith.metadata.ls_run_status", "interrupted");
        }
    }
}
