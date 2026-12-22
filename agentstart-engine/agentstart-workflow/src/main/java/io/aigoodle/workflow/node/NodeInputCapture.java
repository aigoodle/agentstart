package io.aigoodle.workflow.node;

import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.variable.VariableResolver;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Attempt-local input reporting. Parallel nodes and retries never share a capture. */
public final class NodeInputCapture implements AutoCloseable {
    private static final ThreadLocal<Consumer<Map<String, Object>>> CURRENT = new ThreadLocal<>();
    private static final Set<String> PRESENTATION = Set.of(
            "label",
            "description",
            "icon",
            "iconBackground",
            "taskCard",
            "position",
            "selected",
            "structOutput",
            "structOutputEnabled");
    private final Consumer<Map<String, Object>> previous;

    private NodeInputCapture(Consumer<Map<String, Object>> receiver) {
        previous = CURRENT.get();
        CURRENT.set(receiver);
    }

    public static NodeInputCapture open(Consumer<Map<String, Object>> receiver) {
        return new NodeInputCapture(receiver);
    }

    /** Called where the request is constructed, before any external operation can fail. */
    public static void record(Map<String, Object> inputs) {
        Consumer<Map<String, Object>> receiver = CURRENT.get();
        if (receiver != null) receiver.accept(new LinkedHashMap<>(inputs));
    }

    /** Fallback for executors without a request-specific reporter; never copies the variable pool. */
    public static Map<String, Object> parameters(NodeDef node, ExecutionContext context) {
        // Answer owns consumption of stream handles. Pre-rendering here drains the
        // model before its tokens can be forwarded to the chat client.
        if (node.getType() == NodeType.ANSWER) {
            return Map.of("answer", node.getString("answer", node.getString("template", "")));
        }
        Map<String, Object> inputs = new LinkedHashMap<>();
        node.getData().forEach((key, value) -> {
            if (PRESENTATION.contains(key) || ("output".equals(key) && node.getType() != NodeType.END)) return;
            inputs.put(key, resolve(key, value, context));
        });
        return inputs;
    }

    private static Object resolve(String key, Object value, ExecutionContext context) {
        if ((key.endsWith("Selector") || key.equals("variable_selector")) && value instanceof List<?> path) {
            return path.isEmpty()
                    ? null
                    : context.getPool()
                            .get(String.join(
                                    ".", path.stream().map(String::valueOf).toList()));
        }
        if (value instanceof String text) return VariableResolver.render(text, context.getPool());
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            map.forEach(
                    (name, item) -> resolved.put(String.valueOf(name), resolve(String.valueOf(name), item, context)));
            return resolved;
        }
        if (value instanceof List<?> list)
            return list.stream().map(item -> resolve("", item, context)).toList();
        return value;
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
