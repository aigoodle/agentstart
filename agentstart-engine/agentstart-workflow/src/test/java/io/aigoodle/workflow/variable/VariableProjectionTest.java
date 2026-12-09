package io.aigoodle.workflow.variable;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VariableProjectionTest {
    @Test
    void rendersArrayFieldsAndNestedProjectionsWithoutLosingLiteralCharacters() {
        VariablePool pool = new VariablePool();
        pool.put("knowledge", "result[]", List.of(Map.of("text", "第一段 $5\\path"), Map.of("text", "第二段")));
        pool.put("node", "groups", List.of(Map.of("items", List.of(Map.of("text", "nested")))));

        assertThat(VariableResolver.hasReferences("{{#knowledge.result[].text#}}"))
                .isTrue();
        assertThat(VariableResolver.render("<content>{{#knowledge.result[].text#}}</content>", pool))
                .isEqualTo("<content>第一段 $5\\path\n\n第二段</content>");
        assertThat(VariableResolver.render("{{#node.groups[].items[].text#}}", pool))
                .isEqualTo("nested");
    }

    @Test
    void missingOrEmptyArrayFieldsRenderAsEmptyAndScalarTraversalDoesNotReturnPartialValue() {
        VariablePool pool = new VariablePool();
        pool.put("knowledge", "result[]", List.of());
        pool.put("node", "text", "scalar");

        assertThat(VariableResolver.render("<content>{{#knowledge.result[].text#}}</content>", pool))
                .isEqualTo("<content></content>");
        assertThat(VariableResolver.render("{{#missing.result[].text#}}", pool)).isEmpty();
        assertThat(pool.get("node.text.missing")).isNull();
        assertThat(pool.get("node.text")).isEqualTo("scalar");
    }
}
