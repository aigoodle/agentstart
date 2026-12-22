package io.aigoodle.model.provider.volcengine;

import io.aigoodle.model.enums.ModelFeature;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.AbstractModelProvider;
import io.aigoodle.model.provider.CredentialField;
import io.aigoodle.model.provider.CredentialSchema;
import io.aigoodle.model.provider.ModelEndpoint;
import io.aigoodle.model.provider.PredefinedModel;
import java.util.List;
import java.util.Set;

/**
 * Volcengine Ark provider (Doubao and other models hosted on Volcengine). The
 * public API is OpenAI-compatible so we use AgentScope as the transport, but
 * we take over the built-in {@code "volcengine"} preset to:
 * <ul>
 *   <li>expose an explicit {@code endpointId} credential field — Volcengine
 *       identifies an inference deployment by {@code ep-xxx} rather than by model
 *       name — and treat it as the model when set;</li>
 *   <li>ship the current Doubao line-up as predefined models.</li>
 * </ul>
 */
public class VolcengineArkModelProvider extends AbstractModelProvider {

    public static final String NAME = "volcengine";
    public static final String DEFAULT_BASE_URL = "https://ark.cn-beijing.volces.com/api/v3";

    private static final Set<ModelFeature> CHAT_FEATURES =
            Set.of(ModelFeature.STREAM, ModelFeature.TOOL_CALL, ModelFeature.STREAM_TOOL_CALL);

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getLabel() {
        return "Volcengine Ark (Doubao)";
    }

    @Override
    public Set<ModelType> supportedModelTypes() {
        return Set.of(ModelType.LLM, ModelType.TEXT_EMBEDDING, ModelType.VIDEO, ModelType.IMAGE);
    }

    @Override
    public CredentialSchema credentialSchema() {
        return CredentialSchema.of(
                CredentialField.secret("apiKey", "API Key", true),
                CredentialField.builder()
                        .name("endpointId")
                        .label("Endpoint ID (ep-xxx)")
                        .type(CredentialField.Type.TEXT)
                        .required(false)
                        .placeholder("ep-20240611-xxxx (overrides model name when set)")
                        .build(),
                CredentialField.builder()
                        .name("baseUrl")
                        .label("Base URL")
                        .type(CredentialField.Type.TEXT)
                        .required(false)
                        .defaultValue(DEFAULT_BASE_URL)
                        .placeholder(DEFAULT_BASE_URL)
                        .build());
    }

    @Override
    public List<PredefinedModel> predefinedModels() {
        // Volcengine deployments always route through an ep-xxx endpoint id, so these
        // are hints for what to point that endpoint at rather than callable model names.
        return List.of(
                llm("doubao-1-5-pro-32k", 32_000),
                llm("doubao-1-5-pro-256k", 256_000),
                llm("doubao-1-5-lite-32k", 32_000),
                llm("doubao-vision-lite-32k", 32_000),
                embedding("doubao-embedding", 2560),
                PredefinedModel.builder()
                        .model("doubao-seedance-1-5-pro-251215")
                        .label("Seedance 1.5 Pro")
                        .modelType(ModelType.VIDEO)
                        .build(),
                PredefinedModel.builder()
                        .model("doubao-seedream-4-0-250828")
                        .label("Seedream 4.0")
                        .modelType(ModelType.IMAGE)
                        .build(),
                PredefinedModel.builder()
                        .model("doubao-seedream-4-5-251128")
                        .label("Seedream 4.5")
                        .modelType(ModelType.IMAGE)
                        .build());
    }

    @Override
    public io.aigoodle.ai.chat.ChatModel createChatModel(ModelEndpoint endpoint) {
        requireApiKey(endpoint);
        return io.aigoodle.model.adapter.agentscope.AgentScopeProviderModels.openAi(
                this, endpoint, DEFAULT_BASE_URL, effectiveModel(endpoint));
    }

    @Override
    public io.aigoodle.model.image.ImageModel createImageModel(ModelEndpoint endpoint) {
        if (endpoint.getModelType() != ModelType.IMAGE)
            throw new UnsupportedOperationException("Selected Ark model has no image-generation adapter");
        return new SeedreamImageModel(endpoint);
    }

    @Override
    public io.aigoodle.model.video.VideoModel createVideoModel(ModelEndpoint endpoint) {
        return new SeedanceVideoModel(endpoint);
    }

    @Override
    public io.aigoodle.ai.embedding.EmbeddingModel createEmbeddingModel(ModelEndpoint endpoint) {
        requireApiKey(endpoint);
        return io.aigoodle.model.adapter.agentscope.AgentScopeProviderModels.embedding(
                this, endpoint, DEFAULT_BASE_URL, effectiveModel(endpoint), false);
    }

    /** Endpoint id trumps the model name when set — that is how Ark identifies models. */
    private static String effectiveModel(ModelEndpoint endpoint) {
        String endpointId = endpoint.property("endpointId");
        if (endpointId != null && !endpointId.isBlank()) {
            return endpointId;
        }
        return endpoint.getModelName();
    }

    private static PredefinedModel llm(String model, int ctx) {
        return PredefinedModel.builder()
                .model(model)
                .label(model)
                .modelType(ModelType.LLM)
                .features(CHAT_FEATURES)
                .contextLength(ctx)
                .build();
    }

    private static PredefinedModel embedding(String model, int dim) {
        return PredefinedModel.builder()
                .model(model)
                .label(model)
                .modelType(ModelType.TEXT_EMBEDDING)
                .dimensions(dim)
                .build();
    }
}
