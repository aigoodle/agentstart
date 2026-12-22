package io.aigoodle.evaluation.runner;

import static io.aigoodle.common.util.JsonUtils.mapper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.knowledge.AgentKnowledgeSearchTool;
import io.aigoodle.agent.service.AgentService;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.runtime.agentscope.IsolatedAgentScopeRuntime;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.ToolRegistry;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.util.ClassUtils;

/** Isolated AgentScope turns. Only built-in, tenant-bound knowledge search may perform real work.
 * Dynamic integrations are replaced by immutable schema/response pairs, never callable handles. */
record AgentTarget(
        AgentService apps,
        AgentVersionService versions,
        ModelService models,
        ToolRegistry tools,
        SkillResolver skills,
        KnowledgeTarget knowledge) {
    void prepare(String tenant, AppEntity app, ObjectNode snapshot) {
        if (!ClassUtils.isPresent(
                        "io.aigoodle.runtime.agentscope.IsolatedAgentScopeRuntime",
                        getClass().getClassLoader())
                || models == null) throw new IllegalStateException("当前环境未启用隔离 AgentScope 运行时");
        String version = snapshot.path("targetVersionId").asText("draft");
        boolean draft = "draft".equals(version);
        if (!draft && (version.isBlank() || versions == null))
            throw new IllegalArgumentException("请提供已发布的 Agent 版本 ID");
        AgentDefinition definition = draft ? apps.toDefinition(app) : versions.definition(tenant, app.getId(), version);
        snapshot.set("sourceDefinition", mapper().valueToTree(definition));
        if (!tenant.equals(definition.getTenantId()) || !app.getId().equals(definition.getId()))
            throw new SecurityException("Agent 版本不属于目标应用");
        if (!Set.of("NATIVE", "AGENTSCOPE").contains(definition.getRuntimeType())
                || (definition.getRuntimeRef() != null
                        && !definition.getRuntimeRef().isBlank()
                        && !Set.of("default", "agentScopeAgentFactory").contains(definition.getRuntimeRef())))
            throw new IllegalArgumentException("自定义 Agent 运行时不支持隔离评测");
        if (!definition.getDelegateAgentIds().isEmpty()) throw new IllegalArgumentException("暂不支持含子应用委派的 Agent");
        var resolution = skills.resolve(tenant, definition.getSkillIds());
        String prompt = definition.getInstructions() == null ? "" : definition.getInstructions();
        if (resolution.prompt() != null && !resolution.prompt().isBlank()) prompt += "\n\n" + resolution.prompt();
        Set<String> names = new LinkedHashSet<>(definition.getToolNames());
        names.addAll(resolution.toolNames());
        if (names.isEmpty() && !definition.isToolSelectionConfigured() && tools != null)
            names.addAll(tools.names().stream().sorted().toList());
        if (!definition.getDatasetIds().isEmpty()) {
            if (knowledge.pipeline() == null) throw new IllegalStateException("未启用 RAG 检索");
            names.remove(AgentKnowledgeSearchTool.NAME);
            names.remove("knowledge_search");
            snapshot.withObject("/retrievalNodes")
                    .putObject(AgentKnowledgeSearchTool.NAME)
                    .put("topK", definition.getRagConfig().topK())
                    .set("datasetIds", mapper().valueToTree(definition.getDatasetIds()));
            for (String id : definition.getDatasetIds()) knowledge.pin(tenant, id, snapshot, true);
        }
        var schemas = snapshot.putObject("toolSchemas");
        for (String name : names) {
            if (!snapshot.path("mocks").hasNonNull(name))
                throw new IllegalArgumentException("Agent 工具 " + name + " 需要配置模拟返回值");
            if (tools == null || !tools.has(name)) throw new IllegalArgumentException("Agent 工具未注册 " + name);
            var tool = tools.get(name);
            schemas.putObject(name).put("description", tool.description()).put("inputSchema", tool.inputSchema());
        }
        boolean hasModel =
                definition.getModelName() != null && !definition.getModelName().isBlank();
        if (hasModel
                && (definition.getModelProvider() == null
                        || definition.getModelProvider().isBlank()))
            throw new IllegalArgumentException("Agent 模型缺少供应商");
        PlatformTargets.pinModel(
                snapshot,
                "agent",
                hasModel
                        ? models.findOrPreview(
                                tenant, definition.getModelProvider(), definition.getModelName(), ModelType.LLM)
                        : models.previewDefault(tenant, ModelType.LLM));
        var frozen = definition.toBuilder()
                .runtimeRef("default")
                .toolSelectionConfigured(true)
                .toolNames(List.copyOf(names))
                .instructions(prompt)
                .skillIds(List.of())
                .build();
        snapshot.set("definition", mapper().valueToTree(frozen));
        var contract = snapshot.putObject("contract").put("runtime", "AGENTSCOPE_ISOLATED");
        contract.putArray("inputs")
                .addObject()
                .put("variable", "query")
                .put("type", "string")
                .put("required", true);
        contract.putArray("outputs").addObject().put("variable", "answer").put("type", "string");
        contract.set("mockTools", mapper().valueToTree(names));
    }

    ObjectNode execute(String tenant, JsonNode snapshot, JsonNode input, String conversation) {
        AgentDefinition definition = JsonUtils.convert(snapshot.path("definition"), AgentDefinition.class);
        if (!tenant.equals(definition.getTenantId())) throw new SecurityException("Agent 租户不匹配");
        var events = new TargetEvents();
        var allowed = isolatedTools(snapshot, definition, events);
        var history = new EvaluationHistory(tenant, conversation, input.path("messages"));
        var runtime = IsolatedAgentScopeRuntime.create(models, allowed, history);
        var values = PlatformTargets.effectiveInput(input);
        var request = new AgentRequest(
                values.path("query").asText(),
                conversation,
                snapshot.path("timeoutSeconds").asLong(90) * 1000L,
                JsonUtils.parseMap(values.toString()));
        var response = runtime.run(definition, request);
        var result = mapper().createObjectNode()
                .put("status", response.getStatus().name())
                .put("runId", response.getRunId());
        if (response.getText() != null) {
            result.put("answer", response.getText());
            JsonNode output = null;
            if (response.getText().stripLeading().startsWith("{")) {
                try {
                    output = JsonUtils.readTree(response.getText());
                } catch (IllegalArgumentException ignored) {
                    // A prose answer beginning with a brace is not a structured response.
                }
            }
            if (output != null && output.isObject()) result.set("outputs", output);
            else result.putObject("outputs").put("answer", response.getText());
        }
        if (response.getError() != null) result.put("error", response.getError());
        if (response.getUsage() != null && response.getUsage().modelCalls() > 0) {
            result.put("tokens", response.getUsage().totalTokens());
            result.put("modelCalls", response.getUsage().modelCalls());
        }
        events.recordActions(response);
        return events.finish(result);
    }

    List<ToolDefinition> isolatedTools(JsonNode snapshot, AgentDefinition definition, TargetEvents events) {
        List<ToolDefinition> allowed = new ArrayList<>();
        snapshot.path("toolSchemas").fields().forEachRemaining(entry -> {
            String name = entry.getKey();
            allowed.add(new MockTool(
                    name,
                    entry.getValue().path("description").asText(),
                    entry.getValue().path("inputSchema").asText(),
                    snapshot.path("mocks").path(name),
                    events));
        });
        if (!definition.getDatasetIds().isEmpty()) {
            var lookup = new AgentKnowledgeSearchTool(knowledge.pipeline(), definition);
            allowed.add(new ToolDefinition() {
                @Override
                public String name() {
                    return lookup.name();
                }

                @Override
                public String description() {
                    return lookup.description();
                }

                @Override
                public String inputSchema() {
                    return lookup.inputSchema();
                }

                @Override
                public Object execute(Map<String, Object> args) {
                    events.attempt(name(), mapper().valueToTree(args), "READ_ONLY", null);
                    Object value = lookup.execute(args);
                    JsonNode result = mapper().valueToTree(value);
                    if (!result.path("failures").isEmpty() || !result.has("evidence")) events.markRetrievalError();
                    for (JsonNode item : result.path("evidence"))
                        if (!definition
                                .getDatasetIds()
                                .contains(item.path("datasetId").asText()))
                            throw new SecurityException("Agent 检索结果来自目标范围外");
                    events.retrieval(
                            name(),
                            result.path("queries"),
                            result.path("evidence"),
                            definition.getDatasetIds(),
                            definition.getRagConfig().topK());
                    return value;
                }
            });
        }
        return allowed;
    }

    private record MockTool(String name, String description, String inputSchema, JsonNode response, TargetEvents events)
            implements ToolDefinition {
        @Override
        public Object execute(Map<String, Object> args) {
            events.attempt(name, mapper().valueToTree(args), "MOCKED", null);
            return JsonUtils.convert(response, Object.class);
        }
    }
}
