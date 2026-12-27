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
    void capabilityOverridesAreScopedAndCanRemoveLegacyFlags() {
        var registry = new ModelProviderRegistry(
                java.util.List.of(BuiltinModelProviders.qwen(), BuiltinModelProviders.deepseek()),
                java.util.List.of(new ModelCapabilityRule("Qwen", "qwen-vl-max", java.util.Set.of())));
        var type = io.aigoodle.model.enums.ModelType.LLM;
        var stored = java.util.Set.of(io.aigoodle.model.enums.ModelFeature.VISION);
        assertThat(registry.features("qwen", "qwen-vl-max", type, stored)).isEmpty();
        assertThat(registry.features("deepseek", "qwen-vl-max", type, stored)).isEqualTo(stored);
    }

    @Test
    void declarativeCatalogOverridesPresetsWithoutLoadingSdk() {
        var beans = new DefaultListableBeanFactory();
        var properties = new GoodleModelProperties();
        var values = new java.util.HashMap<String, Object>();
        String prefix = "spring-agent.model.providers[0].";
        values.put(prefix + "name", "openai");
        values.put(prefix + "protocol", "partner");
        values.put(prefix + "base-url", "https://example.org/v1");
        values.put(prefix + "models[0].id", "partner-chat");
        values.put(prefix + "models[0].type", "llm");
        values.put(prefix + "models[0].features[0]", "STREAM");
        new org.springframework.boot.context.properties.bind.Binder(
                        new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(values))
                .bind(
                        "spring-agent.model",
                        org.springframework.boot.context.properties.bind.Bindable.ofInstance(properties));
        var registry = new GoodleModelAutoConfiguration()
                .modelProviderRegistry(
                        beans.getBeanProvider(ModelProvider.class),
                        properties,
                        beans.getBeanProvider(ModelBackend.class),
                        mock(io.aigoodle.model.service.ProviderDefinitionService.class));
        assertThat(registry.get("OPENAI").chatProtocol()).isEqualTo("partner");
        assertThat(registry.get("openai").predefinedModels().getFirst().getFeatures())
                .containsExactly(io.aigoodle.model.enums.ModelFeature.STREAM);
        assertThat(registry.get("deepseek").supportedModelTypes())
                .containsExactly(io.aigoodle.model.enums.ModelType.LLM);
        var spec = properties.getProviders().getFirst();
        properties.setProviders(java.util.List.of(spec, spec));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new GoodleModelAutoConfiguration()
                        .modelProviderRegistry(
                                beans.getBeanProvider(ModelProvider.class),
                                properties,
                                beans.getBeanProvider(ModelBackend.class),
                                mock(io.aigoodle.model.service.ProviderDefinitionService.class)))
                .hasMessageContaining("重复");
    }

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
                        beans.getBeanProvider(ModelBackend.class),
                        mock(io.aigoodle.model.service.ProviderDefinitionService.class));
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
