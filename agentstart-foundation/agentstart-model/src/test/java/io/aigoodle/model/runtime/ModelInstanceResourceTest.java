package io.aigoodle.model.runtime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.embedding.*;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.*;
import io.aigoodle.model.registry.ModelProviderRegistry;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ModelInstanceResourceTest {
    static final class Resource implements io.aigoodle.ai.embedding.EmbeddingModel, AutoCloseable {
        final AtomicInteger closes = new AtomicInteger();

        public String getModelName() {
            return "embed";
        }

        public int getDimensions() {
            return 1;
        }

        public reactor.core.publisher.Mono<io.aigoodle.ai.embedding.EmbeddingResponse> embed(
                io.aigoodle.ai.content.ContentBlock block) {
            return reactor.core.publisher.Mono.just(
                    new io.aigoodle.ai.embedding.EmbeddingResponse(new double[] {1}, null));
        }

        public void close() {
            closes.incrementAndGet();
        }
    }

    @Test
    void failedDecoratorDoesNotLeakOrCacheTheClient() {
        var provider = mock(ModelProvider.class);
        when(provider.getName()).thenReturn("resource");
        when(provider.implementationKey()).thenReturn("resource");
        var first = new Resource();
        var second = new Resource();
        when(provider.createEmbeddingModel(any())).thenReturn(first, second);
        var endpoint = ModelEndpoint.builder()
                .id("m")
                .providerName("resource")
                .modelType(ModelType.TEXT_EMBEDDING)
                .build();
        try (var factory = new ModelInstanceFactory(
                new ModelProviderRegistry(List.of(provider)), List.of(), List.of((model, ignored) -> {
                    if (model == first) throw new IllegalStateException("policy unavailable");
                    return model;
                }))) {
            assertThrows(IllegalStateException.class, () -> factory.getOrCreate(endpoint));
            assertEquals(1, first.closes.get());
            assertSame(second, factory.getOrCreate(endpoint).getEmbeddingModel());
        }
        assertEquals(1, second.closes.get());
    }

    @Test
    void anonymousEndpointsNeverShareCredentials() {
        var provider = mock(ModelProvider.class);
        when(provider.getName()).thenReturn("resource");
        when(provider.implementationKey()).thenReturn("resource");
        when(provider.createEmbeddingModel(any())).thenAnswer(call -> new Resource());
        var factory = new ModelInstanceFactory(new ModelProviderRegistry(List.of(provider)));
        for (String id : new String[] {null, " "}) {
            var endpoint = ModelEndpoint.builder()
                    .id(id)
                    .providerName("resource")
                    .modelName("shared")
                    .modelType(ModelType.TEXT_EMBEDDING)
                    .apiKey("old")
                    .build();
            try (var first = factory.getOrCreate(endpoint)) {
                endpoint.setApiKey("new");
                try (var next = factory.getOrCreate(endpoint)) {
                    assertNotSame(first, next);
                }
            }
        }
        verify(provider, times(4)).createEmbeddingModel(any());
    }

    @Test
    void tenantEvictionAndShutdownCloseTheNativeClientEvenWhenDecoratorsHideIt() {
        var first = new Resource();
        var second = new Resource();
        var provider = mock(ModelProvider.class);
        when(provider.getName()).thenReturn("resource");
        when(provider.implementationKey()).thenReturn("resource");
        when(provider.createEmbeddingModel(any())).thenReturn(first, second);
        var factory = new ModelInstanceFactory(
                new ModelProviderRegistry(List.of(provider)),
                List.of(),
                List.of((raw, endpoint) -> new EmbeddingModel() {
                    public String getModelName() {
                        return raw.getModelName();
                    }

                    public int getDimensions() {
                        return raw.getDimensions();
                    }

                    public reactor.core.publisher.Mono<EmbeddingResponse> embed(
                            io.aigoodle.ai.content.ContentBlock content) {
                        return raw.embed(content);
                    }
                }));
        for (String tenant : List.of("a", "b"))
            factory.getOrCreate(ModelEndpoint.builder()
                    .tenantId(tenant)
                    .id("same-row")
                    .providerName("resource")
                    .modelName("embed")
                    .modelType(ModelType.TEXT_EMBEDDING)
                    .build());
        factory.evict("a", "same-row");
        assertEquals(1, first.closes.get());
        assertEquals(0, second.closes.get());
        factory.close();
        assertEquals(1, second.closes.get());
        factory.close();
        assertEquals(1, second.closes.get());
    }
}
