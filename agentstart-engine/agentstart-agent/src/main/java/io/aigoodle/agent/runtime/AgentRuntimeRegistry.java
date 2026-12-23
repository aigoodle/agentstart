package io.aigoodle.agent.runtime;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/** 按运行时类型路由请求。新运行通过扩展执行，历史快照按原类型恢复。 */
public final class AgentRuntimeRegistry implements AgentRuntime {
    public static final String NATIVE = "NATIVE";
    public static final String AGENTSCOPE = "AGENTSCOPE";
    private final String defaultRuntime;
    private final AgentRuntime legacyRuntime;
    private io.aigoodle.telemetry.api.ObservationTracer tracer = io.aigoodle.telemetry.api.ObservationTracer.NOOP;

    public void setObservationTracer(io.aigoodle.telemetry.api.ObservationTracer value) {
        tracer = value;
    }

    private final Map<String, AgentRuntimeExtension> extensions;
    private final List<AgentRuntimeInterceptor> interceptors;

    public AgentRuntimeRegistry(AgentRuntime legacyRuntime, List<AgentRuntimeExtension> extensions) {
        this(legacyRuntime, extensions, List.of());
    }

    public AgentRuntimeRegistry(
            AgentRuntime legacyRuntime,
            List<AgentRuntimeExtension> extensions,
            List<AgentRuntimeInterceptor> interceptors) {
        this(legacyRuntime, extensions, interceptors, AGENTSCOPE);
    }

    /** 默认路由仅用于新请求。已落库的运行记录始终交给原运行时恢复。 */
    public AgentRuntimeRegistry(
            AgentRuntime legacyRuntime,
            List<AgentRuntimeExtension> extensions,
            List<AgentRuntimeInterceptor> interceptors,
            String defaultRuntime) {
        this.defaultRuntime = normalizeDefault(defaultRuntime);
        this.legacyRuntime = Objects.requireNonNull(legacyRuntime, "legacyRuntime");
        Map<String, AgentRuntimeExtension> registered = new LinkedHashMap<>();
        if (extensions != null)
            for (AgentRuntimeExtension extension : extensions) {
                String type = normalize(extension.runtimeType());
                if (NATIVE.equals(type)) throw new IllegalArgumentException("NATIVE runtime type is reserved");
                if (registered.putIfAbsent(type, extension) != null) {
                    throw new IllegalArgumentException("Duplicate Agent runtime type: " + type);
                }
            }
        this.extensions = java.util.Collections.unmodifiableMap(registered);
        this.interceptors = interceptors == null
                ? List.of()
                : interceptors.stream()
                        .sorted(java.util.Comparator.comparingInt(AgentRuntimeInterceptor::order))
                        .toList();
    }

    @Override
    public AgentResponse run(
            AgentDefinition definition,
            AgentRequest request,
            Consumer<AgentStep> stepListener,
            Consumer<String> tokenListener) {
        String type = executionType(definition == null ? null : definition.getRuntimeType());
        AgentRuntimeInvocation invocation =
                new AgentRuntimeInvocation(type, definition, request, stepListener, tokenListener);
        return proceed(0, invocation);
    }

    private AgentResponse proceed(int index, AgentRuntimeInvocation invocation) {
        if (index < interceptors.size()) {
            return interceptors
                    .get(index)
                    .intercept(invocation, next -> proceed(index + 1, Objects.requireNonNull(next, "invocation")));
        }
        AgentRuntime target = runtimeForType(invocation.runtimeType());
        return target.run(
                invocation.definition(), invocation.request(), invocation.stepListener(), invocation.tokenListener());
    }

    /** 宿主默认配置必须指向具体扩展，防止 NATIVE 别名指向自身。 */
    public static String normalizeDefault(String value) {
        String type = normalize(value);
        if (NATIVE.equals(type)) throw new IllegalArgumentException("默认运行时不能使用 NATIVE 别名或空值");
        return type;
    }

    /** 新请求、能力查询和隔离评测共用相同的别名与大小写规则。 */
    public static String resolveType(String runtimeType, String defaultRuntime) {
        String type = normalize(runtimeType);
        return NATIVE.equals(type) ? normalizeDefault(defaultRuntime) : type;
    }

    private String executionType(String runtimeType) {
        return resolveType(runtimeType, defaultRuntime);
    }

    private AgentRuntime runtimeForType(String runtimeType) {
        String type = executionType(runtimeType);
        AgentRuntimeExtension extension = extensions.get(type);
        if (extension == null)
            throw new PlatformException("agent_runtime_unavailable", "Agent runtime is not installed: " + type, null);
        return extension;
    }

    public boolean available(String runtimeType) {
        return extensions.containsKey(executionType(runtimeType));
    }

    /** 按实际路由查询能力；未安装的运行时不可用于导出。 */
    public AgentRuntimeCapabilities capabilities(String runtimeType) {
        var extension = extensions.get(executionType(runtimeType));
        return extension == null ? AgentRuntimeCapabilities.NONE : extension.capabilities();
    }

    public List<String> runtimeTypes() {
        return List.copyOf(extensions.keySet());
    }

    @Override
    public Optional<AgentRunSnapshot> findRun(String runId) {
        Optional<AgentRunSnapshot> nativeRun = legacyRuntime.findRun(runId);
        if (nativeRun.isPresent()) return nativeRun;
        for (AgentRuntimeExtension extension : extensions.values()) {
            Optional<AgentRunSnapshot> found = extension.findRun(runId);
            if (found.isPresent()) return found;
        }
        return Optional.empty();
    }

    public Optional<AgentRunSnapshot> findRun(String tenantId, String runId) {
        return findRun(runId).filter(run -> Objects.equals(tenantId, run.tenantId()));
    }

    public List<AgentRunEvent> runEventsForTenant(String tenantId, String runId, long afterSequence, int limit) {
        return runtimeForSnapshot(requireTenantRun(tenantId, runId)).runEvents(runId, afterSequence, limit);
    }

    public AgentResponse resumeForTenant(String tenantId, String runId, AgentResumeCommand command) {
        return resume(requireTenantRun(tenantId, runId), command);
    }

    public AgentRunSnapshot cancelForTenant(String tenantId, String runId) {
        return runtimeForSnapshot(requireTenantRun(tenantId, runId)).cancel(runId);
    }

    @Override
    public List<AgentRunEvent> runEvents(String runId, long afterSequence, int limit) {
        return runtimeForSnapshot(requireRun(runId)).runEvents(runId, afterSequence, limit);
    }

    @Override
    public AgentResponse resume(String runId, AgentResumeCommand command) {
        return resume(requireRun(runId), command);
    }

    /** 使用同一份已授权快照确定归属、恢复协议和链路信息。 */
    private AgentResponse resume(AgentRunSnapshot snapshot, AgentResumeCommand command) {
        String runId = snapshot.runId();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("tenant_id", snapshot.tenantId());
        metadata.put("app_id", snapshot.agentId());
        metadata.put("conversation_id", snapshot.conversationId());
        metadata.put("agent_run_id", runId);
        metadata.put("resumed", true);
        var observation = tracer.start(
                "agent.resume",
                io.aigoodle.telemetry.api.RunType.chain,
                Map.of("decisions", command.allDecisions()),
                metadata);
        try (var scope = io.aigoodle.telemetry.api.ObservationContext.open(observation.context())) {
            var response = runtimeForSnapshot(snapshot).resume(runId, command);
            observation.outputs(java.util.Collections.singletonMap("text", response.getText()));
            observation.end(
                    response.getStatus() == AgentResponse.Status.COMPLETED
                            ? "success"
                            : response.getStatus() == AgentResponse.Status.AWAITING_APPROVAL ? "waiting" : "error",
                    response.getError());
            return response;
        } catch (RuntimeException failure) {
            observation.failure(failure);
            throw failure;
        }
    }

    @Override
    public AgentRunSnapshot cancel(String runId) {
        return runtimeForSnapshot(requireRun(runId)).cancel(runId);
    }

    private AgentRunSnapshot requireRun(String runId) {
        return findRun(runId)
                .orElseThrow(() -> new PlatformException("agent_run_not_found", "Agent run not found", null));
    }

    private AgentRuntime runtimeForSnapshot(AgentRunSnapshot snapshot) {
        AgentDefinition definition = JsonUtils.parse(snapshot.definitionJson(), AgentDefinition.class);
        if (isLegacySnapshot(definition)) return legacyRuntime;
        return runtimeForType(definition.getRuntimeType());
    }

    /** 历史 NATIVE 记录必须沿用原检查点格式，绝不能使用今天配置的默认后端恢复。 */
    public static boolean isLegacySnapshot(AgentDefinition definition) {
        return definition == null || NATIVE.equals(normalize(definition.getRuntimeType()));
    }

    private AgentRunSnapshot requireTenantRun(String tenantId, String runId) {
        return findRun(tenantId, runId)
                .orElseThrow(() -> new PlatformException("agent_run_not_found", "Agent run not found", null));
    }

    private static String normalize(String value) {
        return value == null || value.isBlank()
                ? NATIVE
                : value.trim().replace('-', '_').toUpperCase(Locale.ROOT);
    }
}
