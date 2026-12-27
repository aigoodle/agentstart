package io.aigoodle.workflow.node.builtin;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.model.service.PromptTemplateService;
import io.aigoodle.workflow.chat.ChatFluxHandle;
import io.aigoodle.workflow.chat.ChatStreamSink;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import java.util.List;
import reactor.core.publisher.Flux;

/**
 * Executes an LLM workflow node in structured, streaming or blocking mode.
 * Conversation construction—including saved templates and memory—is delegated
 * to {@link LlmConversationBuilder}, leaving this class focused on model execution.
 */
public class LlmNodeExecutor implements NodeExecutor {

    private final ModelService modelService;
    private final LlmConversationBuilder conversationBuilder;
    private final ArtifactService artifacts;

    public LlmNodeExecutor(ModelService modelService) {
        this(modelService, null, null);
    }

    public LlmNodeExecutor(ModelService modelService, PromptTemplateService promptTemplateService) {
        this(modelService, promptTemplateService, null);
    }

    public LlmNodeExecutor(
            ModelService modelService, PromptTemplateService promptTemplateService, MemoryManager conversationMemory) {
        this(modelService, promptTemplateService, conversationMemory, null);
    }

    public LlmNodeExecutor(
            ModelService modelService,
            PromptTemplateService promptTemplateService,
            MemoryManager conversationMemory,
            ArtifactService artifacts) {
        this.artifacts = artifacts;
        this.modelService = modelService;
        this.conversationBuilder = new LlmConversationBuilder(promptTemplateService, conversationMemory);
    }

    @Override
    public NodeType type() {
        return NodeType.LLM;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        context.throwIfCancelled();
        List<ChatMessage> messages = conversationBuilder.build(node, context);
        java.util.Map<String, Object> inputs = new java.util.LinkedHashMap<>();
        inputs.put("model", node.get("model") == null ? node.get("modelId") : node.get("model"));
        inputs.put(
                "messages",
                messages.stream()
                        .map(message -> {
                            java.util.Map<String, Object> entry = new java.util.LinkedHashMap<>();
                            entry.put("role", message.getRole().name().toLowerCase(java.util.Locale.ROOT));
                            entry.put("content", message.getTextContent());
                            return entry;
                        })
                        .toList());
        io.aigoodle.workflow.node.NodeInputCapture.record(inputs);
        // File bodies are request-local. The workflow trace and checkpoint retain only the original prompt.
        var turn = node.getChatArtifactTurn();
        if (turn != null && !requiresStructuredOutput(node)) {
            var material = io.aigoodle.agent.context.ArtifactPrompt.userMessage(turn, LlmMemoryWindow.from(node).enabled());
            if (material != null) messages.add(messages.size() - 1, material);
        }
        if (node.get("visionArtifactSelector") != null) {
            try {
                messages = LlmVisionInputs.attach(node.get("visionArtifactSelector"), context, messages, artifacts);
            } catch (IllegalArgumentException invalid) {
                return NodeResult.permanentFailure("vision_input_invalid", invalid.getMessage());
            }
        }
        boolean structuredOutput = requiresStructuredOutput(node);
        if (shouldStream(context.getChatSink(), structuredOutput)) {
            return executeStreaming(node, context, messages);
        }
        return executeBlocking(node, context, messages, structuredOutput);
    }

    private NodeResult executeStreaming(NodeDef node, ExecutionContext context, List<ChatMessage> messages) {
        ChatModel chatModel;
        try {
            chatModel = NodeModelResolver.resolveModel(node, context, modelService);
        } catch (IllegalArgumentException exception) {
            return NodeResult.failure("LLM model initialization failed: " + exception.getMessage());
        }

        var result = NodeResult.empty();
        Flux<String> tokens = chatModel.stream(messages, List.of(), NodeModelResolver.perNodeOptions(node))
                .doOnNext(chunk -> attachUsage(node, chunk, result))
                .mapNotNull(LlmNodeExecutor::extractDelta)
                .filter(delta -> !delta.isEmpty())
                .doOnNext(ignored -> context.throwIfCancelled());
        if (context.getCancellationToken() != null) {
            tokens = tokens.takeUntilOther(context.getCancellationToken().cancellationSignal());
        }
        return result.output("text", new ChatFluxHandle(tokens));
    }

    private NodeResult executeBlocking(
            NodeDef node, ExecutionContext context, List<ChatMessage> messages, boolean structuredOutput) {
        ModelClient chatClient;
        try {
            chatClient = NodeModelResolver.resolve(node, context, modelService);
        } catch (IllegalArgumentException exception) {
            return NodeResult.failure("LLM model initialization failed: " + exception.getMessage());
        }

        ModelClient.Request request = chatClient.prompt().messages(messages);
        ChatOptions nodeOptions = NodeModelResolver.perNodeOptions(node);
        if (nodeOptions != null) {
            request = request.options(nodeOptions);
        }
        var completion = request.call();
        ChatResponse response = completion.chatResponse();
        String content = response == null ? completion.content() : ModelClient.text(response);
        NodeResult result;
        if (structuredOutput) {
            result = LlmStructuredOutputMapper.map(content);
        } else {
            result = NodeResult.of("text", content);
        }
        attachUsage(node, response, result);
        context.throwIfCancelled();
        return result;
    }

    private static boolean shouldStream(ChatStreamSink streamSink, boolean structuredOutput) {
        return !structuredOutput && streamSink != null && streamSink.isStreaming();
    }

    private static String extractDelta(ChatResponse response) {
        return ModelClient.text(response);
    }

    private static boolean requiresStructuredOutput(NodeDef node) {
        Object configuredFlag = node.get("structOutputEnabled");
        if (configuredFlag != null) {
            return configuredFlag instanceof Boolean booleanFlag
                    ? booleanFlag
                    : Boolean.parseBoolean(String.valueOf(configuredFlag));
        }
        return node.get("structOutput") != null;
    }

    static void attachUsage(NodeDef node, ChatResponse response, NodeResult result) {
        if (response == null || response.getUsage() == null) return;
        var usage = response.getUsage();
        result.setChatUsage(new io.aigoodle.agent.api.AgentUsage(
                usage.getInputTokens(), usage.getOutputTokens(), usage.getCachedTokens(), usage.getCacheCreationTokens(),
                usage.getReasoningTokens(), usage.getToolUsePromptTokens(), 1));
        long tokens = usage.getTotalTokens();
        String cost = null;
        String configuredRate = node.getString("costPer1kTokens");
        if (configuredRate != null && tokens > 0) {
            try {
                cost = new java.math.BigDecimal(configuredRate)
                        .multiply(java.math.BigDecimal.valueOf(tokens))
                        .divide(java.math.BigDecimal.valueOf(1000), 8, java.math.RoundingMode.HALF_UP)
                        .stripTrailingZeros()
                        .toPlainString();
            } catch (NumberFormatException ignored) {
            }
        }
        result.usage(tokens, cost);
    }
}
