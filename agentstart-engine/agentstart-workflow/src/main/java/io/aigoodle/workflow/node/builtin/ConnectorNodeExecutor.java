package io.aigoodle.workflow.node.builtin;

import io.aigoodle.channel.ChannelConnectionService;
import io.aigoodle.channel.ChannelOutboundMessage;
import io.aigoodle.channel.ChannelRuntimeRegistry;
import io.aigoodle.channel.ChannelSendResult;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.connector.execution.ConnectorExecutionGateway;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.connector.execution.ConnectorResult;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutionMode;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.node.WorkflowWaitRequest;
import io.aigoodle.workflow.variable.VariableResolver;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Provider-neutral connector node; a connector provider is transport infrastructure, not a workflow type. */
public class ConnectorNodeExecutor implements NodeExecutor {
    private static final java.util.regex.Pattern WHOLE_REFERENCE =
            java.util.regex.Pattern.compile("^\\{\\{#\\s*([a-zA-Z0-9_\\-.\\[\\]]+)\\s*#}}$");
    private final ConnectorExecutionGateway gateway;
    private final io.aigoodle.connector.registry.ConnectorRegistry registry;
    private final ChannelConnectionService channelConnections;
    private final ChannelRuntimeRegistry channelRuntimes;
    private final io.aigoodle.memory.MemoryManager memory;

    public ConnectorNodeExecutor(ConnectorExecutionGateway gateway) {
        this(gateway, null, null);
    }

    public ConnectorNodeExecutor(
            ConnectorExecutionGateway gateway,
            ChannelConnectionService channelConnections,
            ChannelRuntimeRegistry channelRuntimes) {
        this(gateway, channelConnections, channelRuntimes, null);
    }

    public ConnectorNodeExecutor(
            ConnectorExecutionGateway gateway,
            ChannelConnectionService channelConnections,
            ChannelRuntimeRegistry channelRuntimes,
            io.aigoodle.connector.registry.ConnectorRegistry registry) {
        this(gateway, channelConnections, channelRuntimes, registry, null);
    }

    public ConnectorNodeExecutor(
            ConnectorExecutionGateway gateway,
            ChannelConnectionService channelConnections,
            ChannelRuntimeRegistry channelRuntimes,
            io.aigoodle.connector.registry.ConnectorRegistry registry,
            io.aigoodle.memory.MemoryManager memory) {
        this.registry = registry;
        this.gateway = gateway;
        this.channelConnections = channelConnections;
        this.channelRuntimes = channelRuntimes;
        this.memory = memory;
    }

    @Override
    public NodeType type() {
        return NodeType.CONNECTOR;
    }

    @Override
    public void validateConfiguration(NodeDef node, boolean inIteration) {
        PluginActionContract.validate(node, inIteration, registry);
    }

    @Override
    public java.time.Duration defaultTimeout(NodeDef node, java.time.Duration fallback) {
        if (registry == null
                || !"plugin".equals(node.getString("provider"))
                || "CHANNEL_MESSAGE".equalsIgnoreCase(node.getString("connectorMode"))) return fallback;
        var action = registry.get(new ConnectorKey("plugin", required(node, "connectorId")))
                .action(required(node, "actionId"));
        var timeout = action.timeout();
        if (timeout == null || timeout.isZero() || timeout.isNegative()) return fallback;
        // The action contract can extend the normal default but cannot silently shorten it.
        return timeout.compareTo(fallback) > 0 ? timeout : fallback;
    }

    @Override
    public NodeExecutionMode executionMode(NodeDef node) {
        if ("plugin".equals(node.getString("provider"))) {
            // Trust the registered action contract, not an idempotency flag in saved graph JSON.
            if (registry == null) return NodeExecutionMode.SIDE_EFFECT;
            var action = registry.get(new ConnectorKey("plugin", required(node, "connectorId")))
                    .action(required(node, "actionId"));
            return action.idempotent() ? NodeExecutionMode.IDEMPOTENT : NodeExecutionMode.SIDE_EFFECT;
        }
        return NodeExecutionMode.IDEMPOTENT;
    }

    @Override
    public boolean resumable(NodeDef node) {
        if ("plugin".equals(node.getString("provider")) && executionMode(node) == NodeExecutionMode.SIDE_EFFECT)
            return false; // A caller-supplied key cannot make a non-idempotent vendor operation replayable.
        return NodeExecutor.super.resumable(node);
    }

    @Override
    public java.time.Duration attemptTimeout(NodeDef node, java.time.Duration fallback) {
        var limit = NodeExecutor.super.attemptTimeout(node, fallback);
        if ("plugin".equals(node.getString("provider"))
                && "media.image".equals(node.getString("connectorId"))
                && "generate".equals(node.getString("actionId"))
                && node.get("inputs") instanceof Map<?, ?> inputs
                && inputs.containsKey("timeoutSeconds")) {
            var parameters = new LinkedHashMap<String, Object>();
            parameters.put("timeoutSeconds", inputs.get("timeoutSeconds"));
            var imageLimit = io.aigoodle.model.image.ImageModelTimeout.resolve(parameters)
                    .plusSeconds(30);
            // Legacy designer timeoutMillis (often 180s) must not truncate the selected model timeout.
            if (imageLimit.compareTo(limit) > 0) return imageLimit;
        }
        return limit;
    }

    @Override
    public NodeResult execute(NodeDef node, ExecutionContext context) {
        context.throwIfCancelled();
        if ("CHANNEL_MESSAGE".equalsIgnoreCase(node.getString("connectorMode"))) {
            return sendChannelMessage(node, context);
        }
        String provider = required(node, "provider");
        String connectorId = required(node, "connectorId");
        String actionId = required(node, "actionId");
        Map<String, Object> arguments = new LinkedHashMap<>(resolveArguments(node.get("inputs"), context));
        String inputTemplate = node.getString("inputText");
        // Designer defaults include an empty compatibility input. It is not an
        // action argument, especially for plugins with additionalProperties=false.
        if (inputTemplate != null && !inputTemplate.isBlank())
            arguments.put(node.getString("inputField", "input"), render(inputTemplate, context));
        if ("plugin".equals(provider) && "media.image".equals(connectorId) && "generate".equals(actionId)) {
            Object configuredInputs = node.get("inputs");
            Object reference = configuredInputs instanceof Map<?, ?> values ? values.get("referenceImages") : null;
            String source =
                    switch (reference instanceof String text ? text.trim() : "") {
                        case "{{#sys.current_upload_image#}}" -> "CURRENT_UPLOAD";
                        case "{{#sys.history_image#}}" -> "HISTORY_LATEST";
                        case "{{#sys.history_upload_image#}}" -> "HISTORY_UPLOAD";
                        case "{{#sys.history_generated_image#}}" -> "HISTORY_GENERATED";
                        default -> node.getString("imageReferenceSource", "VARIABLE");
                    };
            if (!"VARIABLE".equals(source)) {
                if (!"IMAGE_TO_IMAGE".equals(arguments.get("mode")))
                    return NodeResult.permanentFailure("image_reference_mode_invalid", "使用所选图片来源时，请将生成方式设为图生图");
                java.util.Optional<Map<String, Object>> image;
                if ("CURRENT_UPLOAD".equals(source)) {
                    image = io.aigoodle.memory.ConversationImages.last(
                            context.getInputs().get("attachments"));
                } else if (List.of("HISTORY_LATEST", "HISTORY_UPLOAD", "HISTORY_GENERATED")
                        .contains(source)) {
                    if (memory == null)
                        return NodeResult.permanentFailure("image_memory_unavailable", "对话记忆服务不可用，无法读取历史图片");
                    var role = "HISTORY_UPLOAD".equals(source)
                            ? io.aigoodle.memory.MemoryRole.USER
                            : "HISTORY_GENERATED".equals(source) ? io.aigoodle.memory.MemoryRole.ASSISTANT : null;
                    String conversation = context.getConversationId();
                    if (conversation == null || conversation.isBlank()) {
                        image = java.util.Optional.empty();
                    } else {
                        String tenant = String.valueOf(context.getInputs()
                                .getOrDefault(
                                        "_memory_tenant_id",
                                        context.getTenantId() == null ? "default" : context.getTenantId()));
                        Object configuredOwner = context.getInputs().get("_memory_owner_id");
                        String owner = configuredOwner == null
                                ? io.aigoodle.memory.MemoryIdentity.owner(conversation)
                                : String.valueOf(configuredOwner);
                        image = io.aigoodle.memory.ConversationImages.latest(
                                memory, tenant, owner, conversation, role, 100);
                    }
                } else {
                    return NodeResult.permanentFailure("image_reference_source_invalid", "不支持的参考图片来源");
                }
                if (image.isPresent()) arguments.put("referenceImages", List.of(image.get()));
                else {
                    arguments.remove("referenceImages");
                    arguments.put("mode", "TEXT_TO_IMAGE");
                }
            }
        }
        if ("plugin".equals(provider) && "media.video".equals(connectorId) && "generate".equals(actionId)) {
            if (!(arguments.get("prompt") instanceof String prompt) || prompt.isBlank())
                return NodeResult.permanentFailure(
                        "video_prompt_required", "视频生成提示词为空，请检查 inputs.prompt 和上游变量");
            String source = node.getString("videoReferenceSource", "VARIABLE");
            if (!"VARIABLE".equals(source)) {
                java.util.Optional<Map<String, Object>> image;
                if ("CURRENT_UPLOAD".equals(source)) {
                    image = io.aigoodle.memory.ConversationImages.last(
                            context.getInputs().get("attachments"));
                } else if (List.of("HISTORY_UPLOAD", "HISTORY_GENERATED", "HISTORY_LATEST")
                        .contains(source)) {
                    if (memory == null)
                        return NodeResult.permanentFailure("video_image_memory_unavailable", "无法读取会话参考图片，请重新上传");
                    String tenant = String.valueOf(context.getInputs()
                            .getOrDefault(
                                    "_memory_tenant_id",
                                    context.getTenantId() == null ? "default" : context.getTenantId()));
                    String owner = String.valueOf(context.getInputs()
                            .getOrDefault(
                                    "_memory_owner_id",
                                    io.aigoodle.memory.MemoryIdentity.owner(context.getConversationId())));
                    var role = "HISTORY_UPLOAD".equals(source)
                            ? io.aigoodle.memory.MemoryRole.USER
                            : "HISTORY_GENERATED".equals(source) ? io.aigoodle.memory.MemoryRole.ASSISTANT : null;
                    image = io.aigoodle.memory.ConversationImages.latest(
                            memory, tenant, owner, context.getConversationId(), role, 100);
                } else return NodeResult.permanentFailure("video_image_source_invalid", "不支持的视频参考图片来源");
                if (image.isEmpty())
                    return NodeResult.permanentFailure("video_image_required", "当前会话没有可用的参考图片，请上传首帧图片后再生成视频");
                var parameters = new LinkedHashMap<String, Object>();
                if (arguments.get("parameters") instanceof Map<?, ?> values)
                    values.forEach((k, v) -> parameters.put(String.valueOf(k), v));
                parameters.put("img_url", image.get());
                arguments.put("parameters", parameters);
            }
        }
        String connectionId = "DYNAMIC".equalsIgnoreCase(node.getString("connectionSource"))
                ? render(node.getString("connectionIdTemplate"), context)
                : "DEFAULT".equalsIgnoreCase(node.getString("connectionSource"))
                        ? null
                        : node.getString("connectionId");
        ConnectorExecutionContext executionContext = new ConnectorExecutionContext(
                context.getRunId() + ":" + node.getId(),
                context.getTenantId(),
                context.getUserId(),
                null,
                null,
                context.getRunId(),
                node.getId(),
                Map.of(
                        "conversationId",
                        context.getConversationId() == null ? "" : context.getConversationId(),
                        "appId",
                        context.getAppId() == null ? "" : context.getAppId()));
        ConnectorExecutionRequest request = new ConnectorExecutionRequest(
                new ConnectorKey(provider, connectorId),
                actionId,
                node.getString("installationId"),
                connectionId,
                arguments,
                executionContext);
        Object pendingTask = context.getPool().namespace(node.getId()).get("_pluginTask");
        if ("plugin".equals(provider)) {
            if (pendingTask != null) {
                request = JsonUtils.convert(
                        context.getPool().namespace(node.getId()).get("_pluginInvocation"),
                        ConnectorExecutionRequest.class);
                if (request == null) return NodeResult.failure("Plugin task invocation is missing from checkpoint");
                var attributes = new LinkedHashMap<>(request.context().attributes());
                attributes.put("pluginTask", pendingTask);
                attributes.put("pluginTaskOperation", "QUERY");
                var original = request.context();
                request = new ConnectorExecutionRequest(
                        request.connector(),
                        request.actionId(),
                        request.installationId(),
                        request.connectionId(),
                        request.arguments(),
                        new ConnectorExecutionContext(
                                original.executionId(),
                                original.tenantId(),
                                original.userId(),
                                original.agentId(),
                                original.workflowId(),
                                original.runId(),
                                original.nodeId(),
                                attributes));
            } else {
                context.getPool().put(node.getId(), "_pluginInvocation", request);
                context.getPool()
                        .put(
                                node.getId(),
                                "_pluginDeadline",
                                Instant.now()
                                        .plusSeconds(
                                                Math.max(1, Math.min(86400, node.getInt("taskTimeoutSeconds", 900))))
                                        .toString());
            }
        }
        io.aigoodle.workflow.node.NodeInputCapture.record(Map.of(
                "provider", provider, "connectorId", connectorId, "actionId", actionId, "inputs", request.arguments()));
        ConnectorResult result = gateway.execute(request);
        if ("plugin".equals(provider) && result.success() && result.metadata().get("pluginTask") != null) {
            Object taskData = result.metadata().get("pluginTask");
            context.getPool().put(node.getId(), "_pluginTask", taskData);
            try {
                context.throwIfCancelled();
            } catch (RuntimeException cancelled) {
                try {
                    cancelWaiting(node, context.getPool().namespace(node.getId()));
                } catch (RuntimeException cleanupFailure) {
                    cancelled.addSuppressed(cleanupFailure);
                }
                throw cancelled;
            }
            var taskEnvelope = JsonUtils.mapper().valueToTree(taskData);
            Instant wake =
                    Instant.parse(taskEnvelope.path("task").path("nextPollAt").asText());
            Instant deadline = Instant.parse(
                    String.valueOf(context.getPool().namespace(node.getId()).get("_pluginDeadline")));
            if (Instant.now().isAfter(deadline)) {
                cancelWaiting(node, context.getPool().namespace(node.getId()));
                return NodeResult.failure("Plugin task deadline exceeded");
            }
            if (wake.isBefore(Instant.now().plusSeconds(1)))
                wake = Instant.now().plusSeconds(1);
            if (wake.isAfter(deadline)) wake = deadline;
            return NodeResult.waiting(new WorkflowWaitRequest(
                    NodeType.SLEEP_UNTIL,
                    "plugin:" + context.getRunId() + ":" + node.getId(),
                    Map.of(),
                    deadline,
                    wake,
                    UUID.randomUUID().toString()));
        }
        context.throwIfCancelled();
        if (!result.success()) {
            String message = result.error() == null
                    ? "Connector execution failed"
                    : result.error().message();
            return result.error() == null
                    ? NodeResult.failure(message)
                    : NodeResult.failure(
                            result.error().code(), message, result.error().retryable());
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("success", true);
        output.put("data", result.data());
        output.put("content", result.content());
        output.put("metadata", result.metadata());
        output.put("provider", provider);
        output.put("connectorId", connectorId);
        output.put("actionId", actionId);
        if (connectionId != null) output.put("connectionId", connectionId);
        var nodeResult = NodeResult.of("result", output);
        if (result.data() instanceof Map<?, ?> data)
            for (String key : List.of("files", "images", "imageUrl", "video", "videoUrl"))
                if (data.containsKey(key)) nodeResult.output(key, data.get(key));
        if (result.data() instanceof Map<?, ?> data && data.get("files") instanceof List<?> files) {
            var images = files.stream()
                    .filter(f -> f instanceof Map<?, ?> m && "image".equals(m.get("kind")))
                    .toList();
            if (!images.isEmpty()) {
                nodeResult.output("images", images);
                nodeResult.output("imageUrl", ((Map<?, ?>) images.getFirst()).get("url"));
            }
            files.stream()
                    .filter(f -> f instanceof Map<?, ?> m && "video".equals(m.get("kind")))
                    .findFirst()
                    .ifPresent(f -> {
                        nodeResult.output("video", f);
                        nodeResult.output("videoUrl", ((Map<?, ?>) f).get("url"));
                    });
        }
        return nodeResult;
    }

    @Override
    public void cancelWaiting(NodeDef node, Map<String, Object> saved) {
        if (!"plugin".equals(node.getString("provider")) || saved.get("_pluginTask") == null) return;
        var request = JsonUtils.convert(saved.get("_pluginInvocation"), ConnectorExecutionRequest.class);
        if (request == null) throw new IllegalStateException("Plugin task invocation is missing");
        var original = request.context();
        var attributes = new LinkedHashMap<>(original.attributes());
        attributes.put("pluginTask", saved.get("_pluginTask"));
        attributes.put("pluginTaskOperation", "CANCEL");
        var result = gateway.execute(new ConnectorExecutionRequest(
                request.connector(),
                request.actionId(),
                request.installationId(),
                request.connectionId(),
                request.arguments(),
                new ConnectorExecutionContext(
                        original.executionId(),
                        original.tenantId(),
                        original.userId(),
                        original.agentId(),
                        original.workflowId(),
                        original.runId(),
                        original.nodeId(),
                        attributes)));
        if (!result.success() || result.metadata().get("pluginTask") != null)
            throw new IllegalStateException("Plugin task cancellation was not confirmed");
    }

    private NodeResult sendChannelMessage(NodeDef node, ExecutionContext context) {
        if (channelConnections == null || channelRuntimes == null)
            return NodeResult.failure("Channel message runtime is unavailable");
        String channelSource = node.getString("channelSource", "REPLY_TRIGGER");
        boolean triggerChannel = "REPLY_TRIGGER".equalsIgnoreCase(channelSource)
                || "TRIGGER".equalsIgnoreCase(channelSource); // legacy saved graphs
        Map<String, Object> trigger = triggerChannel ? findTrigger(context) : Map.of();
        Map<String, Object> message = triggerChannel ? findStartObject(context, "message") : Map.of();
        String connectionId = triggerChannel
                ? text(trigger.get("connectionId"))
                : render(node.getString("channelConnectionId"), context);
        if (connectionId == null) return NodeResult.failure("Message connector connection is required");
        ChannelConnectionService.View connection = channelConnections.get(connectionId, context.getTenantId());
        if (!"ACTIVE".equals(connection.desiredStatus())) return NodeResult.failure("Message connector is disabled");
        if ("USER".equalsIgnoreCase(connection.ownerType())
                && (context.getUserId() == null || !context.getUserId().equals(connection.ownerId()))) {
            return NodeResult.failure("Current user cannot use this message connector account");
        }
        String targetId =
                triggerChannel ? text(message.get("replyTargetId")) : render(node.getString("targetId"), context);
        if (triggerChannel && targetId == null) targetId = text(message.get("senderId"));
        String conversationId = triggerChannel
                ? text(message.get("conversationId"))
                : render(node.getString("channelConversationId"), context);
        String content = render(node.getString("messageContent"), context);
        if (targetId == null) return NodeResult.failure("Message target is required");
        if (content == null) return NodeResult.failure("Message content is required");
        ChannelSendResult sent = channelRuntimes
                .require(connection.provider(), connection.runtimeNodeId())
                .sendWithResult(new ChannelOutboundMessage(
                        connection.channelId(),
                        connection.runtimeAccountId(),
                        targetId,
                        conversationId,
                        content,
                        node.getString("messageType", "TEXT"),
                        java.util.List.of(),
                        Map.of(),
                        Map.of("idempotencyKey", context.getRunId() + ":" + node.getId())));
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("success", true);
        output.put("connectionId", connection.id());
        output.put("provider", connection.provider());
        output.put("channelId", connection.channelId());
        output.put("targetId", targetId);
        output.put("conversationId", conversationId);
        output.put("messageType", node.getString("messageType", "TEXT"));
        if (sent.platformMessageId() != null) output.put("messageId", sent.platformMessageId());
        output.put("metadata", sent.metadata());
        return NodeResult.of("result", output);
    }

    private static Map<String, Object> findTrigger(ExecutionContext context) {
        for (Map<String, Object> namespace : context.getPool().snapshot().values()) {
            Object value = namespace.get("triggers");
            if (value instanceof Map<?, ?> map && "connector".equalsIgnoreCase(String.valueOf(map.get("type")))) {
                Map<String, Object> result = new LinkedHashMap<>();
                map.forEach((key, item) -> result.put(String.valueOf(key), item));
                return result;
            }
        }
        return Map.of();
    }

    private static Map<String, Object> findStartObject(ExecutionContext context, String key) {
        for (Map<String, Object> namespace : context.getPool().snapshot().values()) {
            Object value = namespace.get(key);
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> result = new LinkedHashMap<>();
                map.forEach((name, item) -> result.put(String.valueOf(name), item));
                return result;
            }
        }
        return Map.of();
    }

    private static String render(String template, ExecutionContext context) {
        if (template == null || template.isBlank()) return null;
        Object value = VariableResolver.render(template, context.getPool());
        return text(value);
    }

    private static String text(Object value) {
        return value == null || String.valueOf(value).isBlank() ? null : String.valueOf(value);
    }

    private static String required(NodeDef node, String key) {
        String value = node.getString(key);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Connector node requires '" + key + "'");
        return value;
    }

    private static Map<String, Object> resolveArguments(Object configured, ExecutionContext context) {
        if (!(configured instanceof Map<?, ?> values)) return Map.of();
        Map<String, Object> resolved = new LinkedHashMap<>();
        values.forEach((key, value) -> resolved.put(String.valueOf(key), resolveValue(value, context)));
        return resolved;
    }

    private static Object resolveValue(Object value, ExecutionContext context) {
        if (value instanceof String template) {
            // A whole-field reference retains files, arrays, booleans and numbers.
            // Mixed text remains a rendered string, e.g. prompts and message bodies.
            var reference = WHOLE_REFERENCE.matcher(template.trim());
            if (reference.matches()) {
                Object resolved = context.getPool().get(reference.group(1));
                return resolved == null ? "" : resolved;
            }
            return VariableResolver.render(template, context.getPool());
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            map.forEach((key, item) -> resolved.put(String.valueOf(key), resolveValue(item, context)));
            return resolved;
        }
        if (value instanceof java.util.List<?> list) {
            return list.stream().map(item -> resolveValue(item, context)).toList();
        }
        return value;
    }
}
