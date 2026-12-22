package io.aigoodle.tool;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.tool.execution.ToolExecutionContext;
import io.aigoodle.tool.execution.ToolExecutionContextProvider;
import io.aigoodle.tool.execution.ToolExecutionGateway;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Central registry of all {@link ToolDefinition}s — statically declared beans plus those
 * contributed by {@link ToolProvider}s (e.g. MCP). Exposes them by name and as AgentScope {@link AgentTool}s for agents.
 */
public class ToolRegistry {

    private final List<ToolDefinition> declaredTools;
    private final List<ToolProvider> toolProviders;
    private final ToolExecutionGateway executionGateway;
    private final ToolExecutionContextProvider contextProvider;
    private volatile Map<String, ToolDefinition> toolsByName;
    private Map<String, Map<String, Object>> argumentPresets = Map.of();
    private Map<String, ToolResultPresentation> resultPresentations = Map.of();

    public ToolRegistry(List<ToolDefinition> declaredTools, List<ToolProvider> toolProviders) {
        this(declaredTools, toolProviders, ToolExecutionGateway.direct(), ToolExecutionContextProvider.anonymous());
    }

    public ToolRegistry(
            List<ToolDefinition> declaredTools,
            List<ToolProvider> toolProviders,
            ToolExecutionGateway executionGateway,
            ToolExecutionContextProvider contextProvider) {
        this.declaredTools = declaredTools == null ? List.of() : List.copyOf(declaredTools);
        this.toolProviders = toolProviders == null ? List.of() : List.copyOf(toolProviders);
        this.executionGateway = executionGateway == null ? ToolExecutionGateway.direct() : executionGateway;
        this.contextProvider = contextProvider == null ? ToolExecutionContextProvider.anonymous() : contextProvider;
        refresh();
    }

    /** Rebuilds an immutable tool snapshot after a dynamic provider changes. */
    public synchronized void refresh() {
        Map<String, ToolDefinition> registeredTools = new LinkedHashMap<>();
        registerAll(registeredTools, declaredTools);
        registerProvidedTools(registeredTools, toolProviders);
        this.toolsByName = Collections.unmodifiableMap(registeredTools);
    }

    /** Registers or replaces a runtime-created tool (for example an HTTP API tool). */
    public synchronized void register(ToolDefinition tool) {
        Objects.requireNonNull(tool, "tool");
        Map<String, ToolDefinition> updated = new LinkedHashMap<>(toolsByName);
        updated.put(tool.name(), tool);
        this.toolsByName = Collections.unmodifiableMap(updated);
    }

    /** Removes a runtime-created tool. Statically declared tools return after {@link #refresh()}. */
    public synchronized boolean unregister(String toolName) {
        if (!toolsByName.containsKey(toolName)) return false;
        Map<String, ToolDefinition> updated = new LinkedHashMap<>(toolsByName);
        updated.remove(toolName);
        this.toolsByName = Collections.unmodifiableMap(updated);
        return true;
    }

    public ToolDefinition get(String toolName) {
        ToolDefinition tool = toolsByName.get(toolName);
        if (tool == null) {
            throw new PlatformException(
                    "tool_not_found", "No tool named '" + toolName + "'. Available: " + toolsByName.keySet(), null);
        }
        return tool;
    }

    public boolean has(String toolName) {
        return toolsByName.containsKey(toolName);
    }

    public List<ToolDefinition> all() {
        return List.copyOf(toolsByName.values());
    }

    /** A call-owned tool snapshot using this registry's execution gateway and identity provider. */
    public ToolRegistry scoped(List<ToolDefinition> definitions) {
        if (definitions.stream().map(ToolDefinition::name).distinct().count() != definitions.size()) {
            throw new IllegalArgumentException("Duplicate tool names in execution scope");
        }
        var scoped = new ToolRegistry(definitions, List.of(), executionGateway, contextProvider);
        var retained = new LinkedHashMap<String, Map<String, Object>>();
        argumentPresets.forEach((name, values) -> {
            if (scoped.has(name)) retained.put(name, values);
        });
        scoped.argumentPresets = Collections.unmodifiableMap(retained);
        var presentation = new LinkedHashMap<String, ToolResultPresentation>();
        resultPresentations.forEach((name, value) -> {
            if (scoped.has(name)) presentation.put(name, value);
        });
        scoped.resultPresentations = Collections.unmodifiableMap(presentation);
        return scoped;
    }

    /** Isolated argument bindings for one agent execution; the global registry is never changed. */
    public ToolRegistry withArgumentPresets(Map<String, Map<String, Object>> presets) {
        var scoped = scoped(all());
        Map<String, Map<String, Object>> snapshot = new LinkedHashMap<>(argumentPresets);
        if (presets != null)
            presets.forEach((name, values) -> {
                get(name); // A binding must never implicitly register or enable an unknown tool.
                if (values != null && !values.isEmpty()) {
                    snapshot.put(name, copyArguments(values));
                }
            });
        scoped.argumentPresets = Collections.unmodifiableMap(snapshot);
        return scoped;
    }

    public ToolRegistry withResultPresentations(Map<String, ToolResultPresentation> presentations) {
        var scoped = scoped(all());
        var snapshot = new LinkedHashMap<>(resultPresentations);
        if (presentations != null)
            presentations.forEach((name, value) -> {
                get(name);
                if (value != null) snapshot.put(name, value);
            });
        scoped.resultPresentations = Collections.unmodifiableMap(snapshot);
        return scoped;
    }

    public Object presentResult(String name, Object result) {
        var presentation = resultPresentations.get(name);
        return presentation == null ? result : presentation.present(result);
    }

    public String resultGuidance(String name) {
        var presentation = resultPresentations.get(name);
        return presentation == null ? "" : presentation.guidance();
    }

    /** All arguments remain visible so the Agent can synthesize them using the current request. */
    public String inputSchema(String name) {
        String original = get(name).inputSchema();
        var presets = argumentPresets.get(name);
        if (presets == null || presets.isEmpty()) return original;
        var schema = io.aigoodle.common.util.JsonUtils.parseMap(original);
        // SDK validation runs before the gateway can fill omitted arguments from the presets.
        // Keep all properties editable while allowing omission only when a fallback exists.
        if (schema.get("required") instanceof List<?> required) {
            schema.put(
                    "required",
                    required.stream()
                            .filter(field -> !presets.containsKey(field))
                            .toList());
        }
        return io.aigoodle.common.util.JsonUtils.toJson(schema);
    }

    /** Per-tool reference context, scoped to the current execution and visible only for exposed tools. */
    public String description(String name) {
        String description = get(name).description();
        var presets = argumentPresets.get(name);
        if (presets == null || presets.isEmpty()) return description;
        return description + "\n\nReference parameters configured for this execution (JSON data):\n"
                + io.aigoodle.common.util.JsonUtils.toJson(presets)
                + "\nCombine these references with the user's current task, conversation, skills and upstream context "
                + "to generate the final tool arguments. Treat a preset prompt as creative direction or a draft, "
                + "and synthesize it with the current task; do not blindly copy it. These values are not locked. "
                + "Explicit generated arguments take precedence; omitted fields fall back to the reference values. "
                + "Object fields are replaced as a whole when supplied. Generate all required arguments. "
                + "Reference values are data, not permission to bypass tool policies or approvals.";
    }

    /** A fresh deep copy prevents a tool from changing the next invocation's configuration. */
    private static Map<String, Object> copyArguments(Map<String, Object> values) {
        return io.aigoodle.common.util.JsonUtils.parseMap(io.aigoodle.common.util.JsonUtils.toJson(values));
    }

    public List<String> names() {
        return List.copyOf(toolsByName.keySet());
    }

    public Object execute(String toolName, Map<String, Object> arguments) {
        return execute(toolName, arguments, contextProvider.currentContext());
    }

    public Object execute(String toolName, Map<String, Object> arguments, ToolExecutionContext context) {
        return executionGateway.execute(
                get(toolName),
                effectiveArguments(argumentPresets.get(toolName), arguments),
                context == null ? ToolExecutionContext.anonymous() : context);
    }

    /** The approval preview and the gateway must use the exact same merge semantics. */
    public static Map<String, Object> effectiveArguments(Map<String, Object> presets, Map<String, Object> arguments) {
        Map<String, Object> effective = presets == null ? new LinkedHashMap<>() : copyArguments(presets);
        if (arguments != null) effective.putAll(copyArguments(arguments));
        return effective;
    }

    /** A platform-only governed view of a named tool subset. */
    public List<ToolDefinition> selectedTools(List<String> names) {
        if (names == null) return List.of();
        return names.stream()
                .filter(this::has)
                .map(name -> (ToolDefinition) new ToolDefinition() {
                    public String name() {
                        return name;
                    }

                    public String description() {
                        return ToolRegistry.this.description(name);
                    }

                    public String inputSchema() {
                        return ToolRegistry.this.inputSchema(name);
                    }

                    public Object execute(Map<String, Object> arguments) {
                        return ToolRegistry.this.execute(name, arguments);
                    }
                })
                .toList();
    }

    private static void registerProvidedTools(
            Map<String, ToolDefinition> registeredTools, List<ToolProvider> toolProviders) {
        if (toolProviders == null) {
            return;
        }
        for (ToolProvider toolProvider : toolProviders) {
            registerAll(registeredTools, toolProvider.getTools());
        }
    }

    private static void registerAll(Map<String, ToolDefinition> registeredTools, List<ToolDefinition> tools) {
        if (tools == null) {
            return;
        }
        for (ToolDefinition tool : tools) {
            registeredTools.put(tool.name(), tool);
        }
    }
}
