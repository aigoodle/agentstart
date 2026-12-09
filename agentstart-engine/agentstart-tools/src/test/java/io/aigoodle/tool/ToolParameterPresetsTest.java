package io.aigoodle.tool;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.tool.execution.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ToolParameterPresetsTest {
    @Test
    void mergesBeforeTheGatewayPreservesContextAndDoesNotChangeGlobalTools() {
        var received = new AtomicReference<Map<String, Object>>();
        var identity = new AtomicReference<ToolExecutionContext>();
        var tool = new ContextualToolDefinition() {
            public String name() {
                return "generate";
            }

            public String description() {
                return "Generate";
            }

            public String inputSchema() {
                return "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"prompt\":{\"type\":\"string\"},\"model\":{\"type\":\"object\"},\"watermark\":{\"type\":\"boolean\"}},\"required\":[\"prompt\",\"model\"]}";
            }

            public Object execute(Map<String, Object> args, ToolExecutionContext context) {
                identity.set(context);
                return args;
            }
        };
        ToolExecutionGateway gateway = (definition, args, context) -> {
            assertSame(tool, definition, "The original tool and metadata must reach policies and the gateway");
            received.set(args);
            return ToolExecutionGateway.invoke(definition, args, context);
        };
        var registry = new ToolRegistry(List.of(tool), List.of(), gateway, ToolExecutionContextProvider.anonymous());
        var selected = new LinkedHashMap<String, Object>();
        selected.put("modelId", "image-fixed");
        var fixed = new LinkedHashMap<String, Object>();
        fixed.put("model", selected);
        fixed.put("watermark", false);
        fixed.put("prompt", "Soft lighting");
        var bound = registry.withArgumentPresets(Map.of("generate", fixed));
        selected.put("modelId", "changed-after-binding");
        var context = new ToolExecutionContext("call", "tenant", "owner", "conversation", Map.of("node_id", "agent"));
        bound.execute(
                "generate",
                Map.of("prompt", "A poster", "model", Map.of("modelId", "model-invented"), "watermark", true),
                context);
        assertSame(context, identity.get());
        assertEquals(Map.of("modelId", "model-invented"), received.get().get("model"));
        assertEquals(true, received.get().get("watermark"));
        assertEquals("A poster", received.get().get("prompt"));
        @SuppressWarnings("unchecked")
        var modified = (Map<String, Object>) received.get().get("model");
        modified.put("modelId", "tool-mutated");
        bound.execute("generate", Map.of("prompt", "Second"), context);
        assertEquals(Map.of("modelId", "image-fixed"), received.get().get("model"));
        assertEquals(false, received.get().get("watermark"));
        bound.execute("generate", Map.of(), context);
        assertEquals("Soft lighting", received.get().get("prompt"));
        var schema = JsonUtils.parseMap(bound.inputSchema("generate"));
        assertEquals(List.of(), schema.get("required"));
        assertEquals(Set.of("prompt", "model", "watermark"), ((Map<?, ?>) schema.get("properties")).keySet());
        assertTrue(bound.description("generate").contains("image-fixed"));
        assertTrue(bound.selectedTools(List.of("generate"))
                .getFirst()
                .description()
                .contains("Explicit generated arguments take precedence"));
        assertEquals("Generate", registry.description("generate"));
        assertEquals(tool.inputSchema(), registry.inputSchema("generate"));
        registry.execute("generate", Map.of("prompt", "Global", "model", Map.of("modelId", "global")), context);
        assertEquals(Map.of("modelId", "global"), received.get().get("model"));
        var other = registry.withArgumentPresets(Map.of("generate", Map.of("model", Map.of("modelId", "other-node"))));
        other.execute("generate", Map.of(), context);
        assertEquals(Map.of("modelId", "other-node"), received.get().get("model"));
        assertThrows(RuntimeException.class, () -> registry.withArgumentPresets(Map.of("unknown", Map.of("x", 1))));
    }
}
