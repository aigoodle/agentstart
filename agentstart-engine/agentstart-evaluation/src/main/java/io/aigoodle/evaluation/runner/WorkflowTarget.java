package io.aigoodle.evaluation.runner;

import static io.aigoodle.common.util.JsonUtils.mapper;
import static io.aigoodle.evaluation.runner.PlatformTargets.required;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.model.service.PromptTemplateService;
import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowCompiler;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.engine.WorkflowRunOptions;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.entity.WorkflowEntity;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.NodeExecutor;
import io.aigoodle.workflow.node.NodeResult;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.node.builtin.AnswerNodeExecutor;
import io.aigoodle.workflow.node.builtin.EndNodeExecutor;
import io.aigoodle.workflow.node.builtin.IfElseNodeExecutor;
import io.aigoodle.workflow.node.builtin.KnowledgeRetrievalNodeExecutor;
import io.aigoodle.workflow.node.builtin.ListOperatorNodeExecutor;
import io.aigoodle.workflow.node.builtin.LlmNodeExecutor;
import io.aigoodle.workflow.node.builtin.NodeModelReference;
import io.aigoodle.workflow.node.builtin.ParameterExtractorNodeExecutor;
import io.aigoodle.workflow.node.builtin.QuestionClassifierNodeExecutor;
import io.aigoodle.workflow.node.builtin.StartNodeExecutor;
import io.aigoodle.workflow.node.builtin.TemplateTransformNodeExecutor;
import io.aigoodle.workflow.node.builtin.VariableAggregatorNodeExecutor;
import io.aigoodle.workflow.node.builtin.VariableAssignerNodeExecutor;
import io.aigoodle.workflow.service.WorkflowService;
import io.aigoodle.workflow.variable.VariableResolver;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The preview and persistent execution paths both write business history. Build a private engine
 * with a closed executor list instead, including an interceptor in place of every external action. */
record WorkflowTarget(
        WorkflowService workflows, ModelService models, PromptTemplateService prompts, KnowledgeTarget knowledge) {
    private static final EnumSet<NodeType> MOCK_ONLY = EnumSet.of(
            NodeType.HTTP_REQUEST,
            NodeType.SERVICE_API,
            NodeType.CONNECTOR,
            NodeType.TOOL,
            NodeType.AGENT,
            NodeType.CODE,
            NodeType.VIDEO_GENERATION,
            NodeType.DOCUMENT_EXTRACTOR);
    private static final EnumSet<NodeType> SAFE = EnumSet.of(
            NodeType.START,
            NodeType.END,
            NodeType.ANSWER,
            NodeType.IF_ELSE,
            NodeType.TEMPLATE_TRANSFORM,
            NodeType.VARIABLE_AGGREGATOR,
            NodeType.VARIABLE_ASSIGNER,
            NodeType.LIST_OPERATOR,
            NodeType.KNOWLEDGE_RETRIEVAL,
            NodeType.LLM,
            NodeType.PARAMETER_EXTRACTOR,
            NodeType.QUESTION_CLASSIFIER);

    void prepare(String tenant, ObjectNode snapshot) {
        if (workflows == null) throw new IllegalStateException("未启用工作流");
        String appId = required(snapshot, "appId");
        String version = snapshot.path("targetVersionId").asText("draft");
        boolean draft = "draft".equals(version);
        WorkflowEntity workflow = workflows.require(tenant, draft ? appId : version);
        if (!tenant.equals(workflow.getTenantId())
                || !appId.equals(workflow.getAppId())
                || draft != "draft".equals(workflow.getVersion())
                || (!draft && !Boolean.TRUE.equals(workflow.getPublished())))
            throw new IllegalArgumentException("无法使用其他应用的流程或未发布版本");
        WorkflowGraph graph = new WorkflowCompiler().compile(workflows.graphOf(workflow));
        snapshot.set("graph", workflow.getGraph().deepCopy());
        snapshot.put("workflowId", workflow.getId());
        snapshot.put("workflowVersion", workflow.getVersion());
        var contract = snapshot.putObject("contract").put("runtime", "WORKFLOW_ENGINE_ISOLATED");
        var inputs = contract.putArray("inputs");
        var outputs = contract.putArray("outputs");
        var nodes = contract.putArray("nodes");
        for (NodeDef node : graph.getNodes()) {
            validateNode(tenant, snapshot, node);
            nodes.addObject()
                    .put("nodeId", node.getId())
                    .put("nodeType", node.getType().name())
                    .put("title", node.getTitle())
                    .put("mock", MOCK_ONLY.contains(node.getType()));
            if (node.getType() == NodeType.START) appendFields(inputs, node.getMapList("variables"));
            if (node.getType() == NodeType.END) {
                appendFields(outputs, node.getMapList("output"));
                if (node.get("outputs") instanceof Map<?, ?> map)
                    map.keySet().forEach(key -> outputs.addObject().put("variable", key.toString()));
                else appendFields(outputs, node.getMapList("outputs"));
            }
        }
    }

    private static void appendFields(ArrayNode fields, List<Map<String, Object>> entries) {
        for (Map<String, Object> entry : entries) {
            JsonNode field = mapper().valueToTree(entry);
            String key = field.path("name").asText(field.path("variable").asText(""));
            if (key.isBlank()) continue;
            fields.addObject()
                    .put("variable", key)
                    .put("type", field.path("type").asText(""))
                    .put("required", field.path("required").asBoolean());
        }
    }

    private void validateNode(String tenant, ObjectNode snapshot, NodeDef node) {
        NodeType type = node.getType();
        JsonNode mock = snapshot.path("mocks").path(node.getId());
        if (MOCK_ONLY.contains(type)) {
            if (!mock.isObject())
                throw new IllegalArgumentException(type + " 节点 " + node.getId() + " 需要按节点 ID 配置模拟输出对象");
            return;
        }
        if (!SAFE.contains(type)) throw new IllegalArgumentException("暂不支持隔离执行 " + type + " 节点 " + node.getId());
        if (!mock.isMissingNode()) throw new IllegalArgumentException("该节点不支持模拟 " + node.getId());
        if (type == NodeType.KNOWLEDGE_RETRIEVAL) {
            if (knowledge.service() == null) throw new IllegalStateException("未启用知识检索服务");
            List<String> ids = KnowledgeRetrievalNodeExecutor.staticDatasetIds(node);
            if (node.get("dataset") instanceof Map<?, ?> data && Boolean.TRUE.equals(data.get("dynamic"))) {
                ids = new ArrayList<>();
                for (JsonNode id : snapshot.path("datasetIds")) if (id.isTextual()) ids.add(id.textValue());
            }
            if (ids.isEmpty()) throw new IllegalArgumentException("检索节点 " + node.getId() + " 需要固定知识库或 datasetIds 许可列表");
            int k = node.getInt("topK", 5);
            if (k < 1 || k > 1000) throw new IllegalArgumentException("检索节点 Top K 超出评测范围 " + node.getId());
            snapshot.withObject("/retrievalNodes")
                    .putObject(node.getId())
                    .put("topK", k)
                    .set("datasetIds", mapper().valueToTree(ids));
            for (String id : ids) knowledge.pin(tenant, id, snapshot, true);
        }
        if (type == NodeType.LLM || type == NodeType.QUESTION_CLASSIFIER || type == NodeType.PARAMETER_EXTRACTOR) {
            if (models == null) throw new IllegalStateException("未启用模型服务");
            var reference = NodeModelReference.from(node);
            if (reference == null) throw new IllegalArgumentException("节点未配置语言模型 " + node.getId());
            PlatformTargets.pinModel(
                    snapshot,
                    node.getId(),
                    reference.entityId() == null
                            ? models.findOrPreview(tenant, reference.provider(), reference.modelName(), ModelType.LLM)
                            : models.require(tenant, reference.entityId()));
            if (node.get("visionArtifactSelector") != null)
                throw new IllegalArgumentException("评测暂不允许读取会话附件 " + node.getId());
            String templateId = node.getString("systemPromptTemplateId");
            if (templateId != null && !templateId.isBlank()) {
                var template = prompts == null ? null : prompts.get(tenant, templateId);
                if (template == null) throw new IllegalArgumentException("提示词模板不存在 " + templateId);
                snapshot.withObject("/templates").put(templateId, template.getContent());
            }
        }
    }

    void validateInput(JsonNode snapshot, JsonNode variables) {
        for (var field : snapshot.path("contract").path("inputs")) {
            String key = field.path("variable").asText();
            JsonNode value = variables.path(key);
            if (value.isMissingNode()) value = variables.path("data").path(key);
            if (value.isMissingNode())
                value = variables.has("parameters")
                        ? variables.path("parameters").path(key)
                        : variables.at("/data/parameters").path(key);
            if (value.isMissingNode()
                    || value.isNull()
                    || (value.isTextual() && value.asText().isBlank())) {
                if (field.path("required").asBoolean()) throw new IllegalArgumentException("缺少开始变量 " + key);
                continue;
            }
            String type = field.path("type").asText().toLowerCase(Locale.ROOT);
            boolean valid =
                    switch (type) {
                        case "number", "float", "double" -> value.isNumber();
                        case "integer", "int", "long" -> value.isIntegralNumber();
                        case "boolean", "bool" -> value.isBoolean();
                        case "array", "list" -> value.isArray();
                        case "object", "map" -> value.isObject();
                        case "string", "text", "paragraph" -> value.isTextual();
                        case "file" -> false;
                        default -> true;
                    };
            if (!valid) throw new IllegalArgumentException("开始变量 " + key + " 不符合类型 " + type);
        }
    }

    ObjectNode execute(String tenant, JsonNode snapshot, JsonNode input, String conversation, String itemId) {
        WorkflowEntity source = new WorkflowEntity();
        source.setGraph(snapshot.path("graph").deepCopy());
        WorkflowGraph graph = workflows.graphOf(source);
        var events = new TargetEvents();
        var memory = new EvaluationHistory(tenant, conversation, input.path("messages"));
        List<NodeExecutor> allowed = new ArrayList<>(List.of(
                new StartNodeExecutor(),
                new EndNodeExecutor(),
                new AnswerNodeExecutor(),
                new IfElseNodeExecutor(),
                new TemplateTransformNodeExecutor(),
                new VariableAssignerNodeExecutor(),
                new VariableAggregatorNodeExecutor(),
                new ListOperatorNodeExecutor(),
                new LlmNodeExecutor(models, prompts, memory),
                new QuestionClassifierNodeExecutor(models, prompts, memory),
                new ParameterExtractorNodeExecutor(models, memory)));
        allowed.add(KnowledgeRetrievalNodeExecutor.withLookup((node, owner, ids, request) -> {
            var scope = snapshot.path("retrievalNodes").path(node.getId()).path("datasetIds");
            if (!tenant.equals(owner)
                    || !scope.isArray()
                    || !ids.stream()
                            .allMatch(id -> contains(scope, id)
                                    && snapshot.path("indexes").has(id)))
                throw new SecurityException("动态检索超出已验证的知识库范围");
            var hits = knowledge.service().retrieveReadOnly(tenant, ids, request);
            var evidence = mapper().createArrayNode();
            for (var hit : hits) {
                if (!ids.contains(hit.getDatasetId())) throw new SecurityException("知识片段来自目标范围外");
                evidence.addObject()
                        .put("segmentId", hit.getSegmentId())
                        .put("documentId", hit.getDocumentId())
                        .put("datasetId", hit.getDatasetId())
                        .put("score", hit.getScore())
                        .put("content", hit.getContent())
                        .put("context", hit.contextText())
                        .put("rank", evidence.size());
            }
            events.retrieval(node.getId(), mapper().valueToTree(request.getQuery()), evidence, ids, request.getTopK());
            return hits;
        }));
        for (NodeType type : MOCK_ONLY) allowed.add(new MockNode(type, snapshot.path("mocks"), events));
        var engine = new WorkflowEngine(new NodeExecutorRegistry(allowed));
        var values = PlatformTargets.effectiveInput(input);
        if ("CHATFLOW".equals(snapshot.path("targetType").asText())) {
            values.put("_chat_history_managed", true).put("_memory_tenant_id", tenant);
        }
        values.put("conversation_id", conversation);
        Duration limit = Duration.ofSeconds(snapshot.path("timeoutSeconds").asInt(90));
        WorkflowRunOptions options = new WorkflowRunOptions(limit, limit, 4, null)
                .withAppId(required(snapshot, "appId"))
                .withTelemetryMetadata(Map.of("evaluation_item_id", itemId));
        var result =
                engine.run(graph, JsonUtils.parseMap(values.toString()), conversation, null, null, tenant, options);
        if (result.getSteps().stream()
                .anyMatch(step -> step.isFailed() && step.getNodeType() == NodeType.KNOWLEDGE_RETRIEVAL))
            events.markRetrievalError();
        return events.finish(observe(result));
    }

    static boolean contains(JsonNode array, String text) {
        for (JsonNode entry : array) if (text.equals(entry.asText())) return true;
        return false;
    }

    private static ObjectNode observe(WorkflowRunResult run) {
        ObjectNode actual = mapper().createObjectNode()
                .put("runId", run.getRunId())
                .put("status", run.getStatus().name())
                .put("answer", run.answer());
        if (run.getTraceId() != null) actual.put("traceId", run.getTraceId());
        if (run.getError() != null) actual.put("error", run.getError());
        actual.set("outputs", mapper().valueToTree(run.getOutputs()));
        var keys = actual.putArray("nodeKeys");
        var steps = actual.putArray("steps");
        var handles = actual.putObject("branchHandles");
        long tokens = 0;
        boolean metered = false;
        BigDecimal cost = null;
        for (StepRecord step : run.getSteps()) {
            keys.add(step.getNodeId());
            if (step.getHandle() != null) handles.put(step.getNodeId(), step.getHandle());
            var item = steps.addObject()
                    .put("nodeId", step.getNodeId())
                    .put("nodeType", step.getNodeType().name())
                    .put("attempt", step.getAttempt())
                    .put("handle", step.getHandle())
                    .put("elapsedMillis", step.getElapsedMillis())
                    .put("failed", step.isFailed());
            if (step.getIterationIndex() != null) item.put("iterationIndex", step.getIterationIndex());
            if (step.getError() != null) item.put("error", step.getError());
            if (step.getNodeType() != NodeType.KNOWLEDGE_RETRIEVAL)
                item.set("outputs", mapper().valueToTree(step.getOutputs()));
            if (step.getTokenCount() != null) {
                metered = true;
                tokens += step.getTokenCount();
            }
            if (step.getCost() != null)
                cost = new BigDecimal(step.getCost()).add(cost == null ? BigDecimal.ZERO : cost);
        }
        if (metered) actual.put("tokens", tokens);
        if (cost != null) actual.put("cost", cost);
        return actual;
    }

    private record MockNode(NodeType type, JsonNode mocks, TargetEvents events) implements NodeExecutor {
        @Override
        public NodeResult execute(NodeDef node, ExecutionContext context) {
            context.throwIfCancelled();
            JsonNode mock = mocks.path(node.getId());
            if (!mock.isObject()) return NodeResult.permanentFailure("missing_mock", "缺少模拟输出 " + node.getId());
            String name =
                    switch (type) {
                        case TOOL -> node.getString("tool", node.getId());
                        case CONNECTOR -> node.getString("connectorId", node.getId()) + "."
                                + node.getString("actionId", "");
                        default -> node.getId();
                    };
            var args = mapper().createObjectNode();
            if (node.get("args") instanceof Map<?, ?> parameters)
                parameters.forEach((key, value) -> args.set(
                        String.valueOf(key),
                        mapper().valueToTree(
                                        value instanceof String expression
                                                ? VariableResolver.render(expression, context.getPool())
                                                : value)));
            if (type == NodeType.CONNECTOR) {
                if (node.get("inputs") instanceof Map<?, ?> parameters)
                    parameters.forEach((key, value) -> args.set(String.valueOf(key), renderValue(value, context)));
                var text = node.getString("inputText");
                if (text != null && !text.isBlank())
                    args.set(node.getString("inputField", "input"), renderValue(text, context));
                if ("CHANNEL_MESSAGE".equalsIgnoreCase(node.getString("connectorMode"))) {
                    args.set("messageContent", renderValue(node.get("messageContent"), context));
                    args.set("targetId", renderValue(node.get("targetId"), context));
                }
            }
            if (type == NodeType.AGENT)
                args.set("query", renderValue(node.getString("query", "{{#sys.query#}}"), context));
            if (type == NodeType.HTTP_REQUEST || type == NodeType.SERVICE_API) {
                args.put("method", node.getString("method", "GET"));
                // Headers, authorization and resolved URLs can contain credentials.
                for (String key : List.of("params", "queryParams", "body"))
                    if (node.get(key) != null) args.set(key, renderValue(node.get(key), context));
            }
            events.attempt(name, args, "MOCKED", node.getId());
            var result = NodeResult.empty();
            JsonUtils.parseMap(mock.toString()).forEach(result::output);
            return result;
        }

        private JsonNode renderValue(Object value, ExecutionContext context) {
            if (value instanceof String template) {
                if (template.matches("\\{\\{#\\s*[a-zA-Z0-9_.\\-\\[\\]]+\\s*#}}")) {
                    Object resolved = context.getPool()
                            .get(template.substring(3, template.length() - 3).trim());
                    return mapper().valueToTree(resolved == null ? "" : resolved);
                }
                return mapper().valueToTree(VariableResolver.render(template, context.getPool()));
            }
            if (value instanceof Map<?, ?> map) {
                var out = mapper().createObjectNode();
                map.forEach((key, item) -> out.set(key.toString(), renderValue(item, context)));
                return out;
            }
            if (value instanceof List<?> list) {
                var out = mapper().createArrayNode();
                list.forEach(item -> out.add(renderValue(item, context)));
                return out;
            }
            return mapper().valueToTree(value);
        }
    }
}
