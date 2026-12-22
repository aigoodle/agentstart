package io.aigoodle.workflow.invocation;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.runtime.AgentRuntimeInterceptor;
import io.aigoodle.agent.runtime.AgentRuntimeInvocation;
import io.aigoodle.agent.service.AgentInvocationSupport;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.enums.ModelType;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.workflow.graph.EdgeDef;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An Agent is a single model consumer. Compile its form with the same rules as a workflow, without running a DAG. */
public final class AgentInvocationBinding implements AgentInvocationSupport, AgentRuntimeInterceptor {
    private static final Pattern PLACEHOLDER =
            Pattern.compile("(?<!\\{)\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}(?!})");
    private final ModelService models;

    public AgentInvocationBinding(ModelService models) {
        this.models = models;
    }

    private record Form(InvocationRuntime runtime, Set<String> variables) {}

    private Form compile(AgentDefinition definition) {
        var source = JsonUtils.parseMap(definition.getUserInputFormJson());
        var start = NodeDef.of("start", NodeType.START);
        start.with("variables", source.getOrDefault("variables", List.of()))
                .with("invocation", source.get("invocation"));
        var agent = NodeDef.of("agent", NodeType.AGENT).with("agentSource", "INLINE");
        agent.with("tools", java.util.stream.Stream.of(definition.getToolNames(), definition.getDelegateAgentIds(),
                        definition.getSkillIds()).flatMap(List::stream).map(name -> Map.of("name", name)).toList());
        var names = new HashSet<String>();
        if (!(start.get("variables") instanceof List<?> fields))
            throw InvocationContract.invalid("Agent 的 variables 必须为数组");
        for (var item : fields) {
            var field = InvocationContract.object(item, "Agent 变量");
            if (!(field.get("ui") instanceof Map<?, ?> ui) || !Boolean.TRUE.equals(ui.get("exposed"))) continue;
            String name = InvocationContract.text(field.get("name"), "Agent 变量名");
            if ("model".equals(ui.get("control"))) {
                if (!"LLM".equals(field.get("modelType")) || agent.get("modelSelector") != null)
                    throw InvocationContract.invalid("独立 Agent 只允许开放一个 LLM 模型变量");
                agent.with("modelSelector", List.of(start.getId(), name));
            } else names.add(name);
        }
        var graph = new WorkflowGraph().addNode(start).addNode(agent)
                .addNode(NodeDef.of("end", NodeType.END))
                .addEdge(EdgeDef.of("start", "agent")).addEdge(EdgeDef.of("agent", "end"));
        String version = definition.getInvocationVersionId();
        if (version == null) version = "draft:" + UUID.nameUUIDFromBytes(
                JsonUtils.toJson(definition).getBytes(StandardCharsets.UTF_8));
        return new Form(new InvocationRuntime(graph, version, definition.getTenantId(), resource(definition), models), names);
    }

    private static String resource(AgentDefinition definition) {
        String trusted = definition.getResourceTenantId();
        return trusted == null || trusted.isBlank() ? definition.getTenantId() : trusted;
    }

    @Override
    public void validatePublication(AgentDefinition definition) {
        compile(definition).runtime().validatePublication();
    }

    @Override
    public Map<String, Object> config(AgentDefinition definition, String entry) {
        return compile(definition).runtime().config(entry);
    }

    @Override
    public Bound bind(AgentDefinition definition, AgentRequest request) {
        Form form = compile(definition);
        var prepared = form.runtime().prepare(request.getVariables());
        var copy = definition.toBuilder().userInputFormJson(null).invocationVersionId(null)
                .instructions(render(definition.getInstructions(), form.variables(), prepared.inputs()));
        if (prepared.graph().node("agent").get("model") instanceof Map<?, ?> selected) {
            String tenant = resource(definition);
            var row = tenant.equals(UserContextHolder.currentTenantId())
                    ? models.previewSelection(tenant, ModelType.LLM, selected)
                    : UserContextHolder.callAs(CurrentUser.builder().tenantId(tenant)
                            .userId(UserContextHolder.currentUserId()).build(),
                            () -> models.previewSelection(tenant, ModelType.LLM, selected));
            copy.modelProvider(row.getProviderName()).modelName(row.getModelName());
        }
        return new Bound(copy.build(), request.toBuilder().variables(prepared.inputs()).build());
    }

    private static String render(String instructions, Set<String> names, Map<String, Object> variables) {
        if (instructions == null || names.isEmpty()) return instructions;
        return PLACEHOLDER.matcher(instructions).replaceAll(match -> {
            String name = match.group(1);
            String replacement = names.contains(name) ? String.valueOf(variables.getOrDefault(name, "")) : match.group();
            return Matcher.quoteReplacement(replacement);
        });
    }

    /** Channel and handoff callers may enter the registry directly. Prepared chat definitions no longer carry a form. */
    @Override
    public int order() {
        return -100;
    }

    @Override
    public AgentResponse intercept(AgentRuntimeInvocation invocation, Chain chain) {
        if (invocation.definition().getUserInputFormJson() == null) return chain.proceed(invocation);
        var request = invocation.request();
        // Handoffs carry the parent workflow inputs and an in-process run hook. Its revision belongs to
        // the parent form. The child is independently pinned to its own published Agent version.
        if (request.getOnRunStarted() != null && request.getVariables() != null) {
            var inherited = new LinkedHashMap<>(request.getVariables());
            inherited.remove("configRevision");
            request = request.toBuilder().variables(inherited).build();
        }
        var bound = bind(invocation.definition(), request);
        return chain.proceed(new AgentRuntimeInvocation(invocation.runtimeType(), bound.definition(), bound.request(),
                invocation.stepListener(), invocation.tokenListener()));
    }
}
