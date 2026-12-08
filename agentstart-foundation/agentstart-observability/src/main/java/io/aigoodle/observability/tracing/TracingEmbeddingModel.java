package io.aigoodle.observability.tracing;

import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.telemetry.api.*;
import java.util.*;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.*;

public final class TracingEmbeddingModel implements EmbeddingModel {
    private final EmbeddingModel delegate;
    private final ObservationTracer tracer;
    private final String provider, model;

    public TracingEmbeddingModel(EmbeddingModel delegate, ObservationTracer tracer, String provider, String model) {
        this.delegate = delegate;
        this.tracer = tracer;
        this.provider = provider;
        this.model = model;
    }

    private ObservationRun start(Object inputs) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("ls_provider", provider);
        meta.put("ls_model_name", model);
        if (ObservationContext.current() == null) meta.put("tenant_id", UserContextHolder.currentTenantId());
        return tracer.start(provider + "/" + model, RunType.embedding, Map.of("texts", inputs), meta);
    }

    public EmbeddingResponse call(EmbeddingRequest request) {
        var run = start(request.getInstructions());
        try (var scope = ObservationContext.open(run.context())) {
            try {
                var response = delegate.call(request);
                run.outputs(Map.of(
                        "count",
                        response.getResults().size(),
                        "dimensions",
                        response.getResults().isEmpty()
                                ? 0
                                : response.getResults().getFirst().getOutput().length));
                run.success();
                return response;
            } catch (RuntimeException e) {
                run.failure(e);
                throw e;
            }
        }
    }

    public float[] embed(Document document) {
        var run = start(List.of(document.getText() == null ? "" : document.getText()));
        try (var scope = ObservationContext.open(run.context())) {
            try {
                float[] vector = delegate.embed(document);
                run.outputs(Map.of("count", 1, "dimensions", vector.length));
                run.success();
                return vector;
            } catch (RuntimeException e) {
                run.failure(e);
                throw e;
            }
        }
    }

    public int dimensions() {
        return delegate.dimensions();
    }
}
