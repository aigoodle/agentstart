package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.node.ExecutionContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LlmOutputDefinitionTest {
    @Test
    void combinesDesignerPromptsWithArrayContractAndNestedFields() {
        NodeDef node = configured(Map.of(
                "name",
                "struct",
                "type",
                "array",
                "children",
                List.of(
                        Map.of("name", "name", "type", "string", "description", "Customer name"),
                        Map.of("name", "tags", "type", "array", "itemsType", "string"))));
        node.with("systemPrompt", Map.of("text", "Extract customers."));
        node.with("userPrompt", Map.of("text", "Input: {{#sys.query#}}"));
        var messages = new LlmConversationBuilder(null, null)
                .build(node, ExecutionContext.start(Map.of("query", "Alice"), null, null));
        assertThat(messages.getFirst().getTextContent())
                .startsWith("Extract customers.")
                .contains("top-level value must be an array", "\"items\"", "Customer name", "\"tags\"");
        assertThat(messages.getLast().getTextContent()).isEqualTo("Input: Alice");
    }

    @Test
    void supportsPrimitiveArraysAndDefaultObjectWithoutWrappingStruct() {
        assertThat(LlmOutputDefinition.instructions(configured(Map.of("type", "array", "itemsType", "number"))))
                .contains("\"items\":{\"type\":\"number\"}", "not a wrapper key");
        assertThat(LlmOutputDefinition.instructions(configured(Map.of("type", "object"))))
                .contains("top-level value must be an object");
    }

    @Test
    void disabledStructureDoesNotAlterPrompts() {
        NodeDef node = configured(Map.of("type", "array")).with("structOutputEnabled", false);
        assertThat(LlmOutputDefinition.instructions(node)).isEmpty();
    }

    private static NodeDef configured(Map<String, Object> root) {
        return NodeDef.of("llm", NodeType.LLM)
                .with("structOutputEnabled", true)
                .with("structOutput", Map.of("data", List.of(root)));
    }
}
