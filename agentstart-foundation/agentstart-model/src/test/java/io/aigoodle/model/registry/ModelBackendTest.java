package io.aigoodle.model.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.model.config.GoodleModelAutoConfiguration;
import io.aigoodle.model.config.GoodleModelProperties;
import io.aigoodle.model.provider.ModelBackend;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.ModelProvider;
import io.aigoodle.model.provider.builtin.BuiltinModelProviders;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class ModelBackendTest {
    @Test
    void oneHostBackendReplacesChatAndEmbeddingsForBeanAndBuiltinCatalogs() {
        var beans = new DefaultListableBeanFactory();
        var backend = mock(ModelBackend.class);
        beans.registerSingleton("backend", backend);
        beans.registerSingleton("customProvider", BuiltinModelProviders.zhipu());
        var registry = new GoodleModelAutoConfiguration()
                .modelProviderRegistry(
                        beans.getBeanProvider(ModelProvider.class),
                        new GoodleModelProperties(),
                        beans.getBeanProvider(ModelBackend.class));
        var chat = mock(ChatModel.class);
        var embedding = mock(EmbeddingModel.class);
        var endpoint =
                ModelEndpoint.builder().modelName("demo").apiKey("offline").build();
        when(backend.chat(eq(registry.get("zhipu")), same(endpoint), anyString(), eq("demo")))
                .thenReturn(chat);
        when(backend.embedding(eq(registry.get("ollama")), same(endpoint), anyString(), eq("demo")))
                .thenReturn(embedding);
        assertThat(registry.get("zhipu").createChatModel(endpoint)).isSameAs(chat);
        assertThat(registry.get("ollama").createEmbeddingModel(endpoint)).isSameAs(embedding);
        assertThat(BuiltinModelProviders.zhipu().createChatModel(endpoint)).isNotSameAs(chat);
    }
}
