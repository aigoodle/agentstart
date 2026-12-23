package io.aigoodle.model.runtime;

import io.aigoodle.ai.chat.ChatModel;
import io.aigoodle.ai.embedding.EmbeddingModel;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.provider.ModelEndpoint;

/** Cached platform model handles. Native framework instances are private to their adapters. */
public final class ModelInstance implements AutoCloseable {
    private final String id;
    private final ModelEndpoint endpoint;
    private final ChatModel agentChat, chat;
    private final EmbeddingModel embedding;
    private final AutoCloseable resource;

    private ModelInstance(
            String id,
            ModelEndpoint endpoint,
            ChatModel agentChat,
            ChatModel chat,
            EmbeddingModel embedding,
            AutoCloseable resource) {
        this.id = id;
        this.endpoint = endpoint;
        this.agentChat = agentChat;
        this.chat = chat;
        this.embedding = embedding;
        this.resource = resource;
    }

    public static ModelInstance forChat(String id, ModelEndpoint endpoint, ChatModel model) {
        return forChat(id, endpoint, model, model);
    }

    public static ModelInstance forChat(String id, ModelEndpoint endpoint, ChatModel raw, ChatModel observed) {
        ChatModel managed = observed == null ? raw : observed;
        return managedChat(id, endpoint, raw, managed, managed);
    }

    /** 原始资源只用于回收，调用方只能取得已应用治理策略的模型。 */
    static ModelInstance managedChat(
            String id, ModelEndpoint endpoint, ChatModel raw, ChatModel managed, ChatModel direct) {
        return new ModelInstance(
                id, endpoint, managed, direct, null, raw instanceof AutoCloseable closeable ? closeable : null);
    }

    public static ModelInstance forEmbedding(
            String id, ModelEndpoint endpoint, EmbeddingModel raw, EmbeddingModel observed) {
        return new ModelInstance(
                id,
                endpoint,
                null,
                null,
                observed == null ? raw : observed,
                raw instanceof AutoCloseable closeable ? closeable : null);
    }

    public static ModelInstance forEmbedding(String id, ModelEndpoint endpoint, EmbeddingModel model) {
        return forEmbedding(id, endpoint, model, model);
    }

    public String getId() {
        return id;
    }

    public ModelEndpoint getEndpoint() {
        return endpoint;
    }

    public ModelType getModelType() {
        return endpoint.getModelType();
    }

    public ChatModel getChatModel() {
        if (chat == null) throw new PlatformException("not_a_chat_model", "Model is not a chat model: " + id, null);
        return chat;
    }

    /** Agent 自行计量，仍须执行与普通调用相同的业务装饰器。 */
    public ChatModel getAgentChatModel() {
        return agentChat == null ? getChatModel() : agentChat;
    }

    /** @deprecated 使用 {@link #getAgentChatModel()}。此兼容入口同样保留治理策略。 */
    @Deprecated(forRemoval = false)
    public ChatModel getProviderChatModel() {
        return getAgentChatModel();
    }

    public ModelClient getChatClient() {
        return ModelClient.create(getChatModel());
    }

    public EmbeddingModel getEmbeddingModel() {
        if (embedding == null)
            throw new PlatformException("not_an_embedding_model", "Model is not an embedding model: " + id, null);
        return embedding;
    }

    public void close() {
        if (resource != null)
            try {
                resource.close();
            } catch (Exception failure) {
                throw new IllegalStateException("Could not close model " + id, failure);
            }
    }
}
