package io.aigoodle.workflow.invocation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.workflow.engine.GraphValidator;
import io.aigoodle.workflow.graph.EdgeDef;
import io.aigoodle.workflow.graph.NodeDef;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.ExecutionContext;
import io.aigoodle.workflow.node.builtin.StartNodeExecutor;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class InvocationContractTest {
    private static final Predicate<InvocationContract.Candidate> ALL = candidate -> true;
    private static final String VERSION = "snapshot-7";
    private static final Map<String, Object> NORMAL = Map.of("modelId", "private-id");
    private static final Map<String, Object> HD = Map.of("providerName", "private-provider", "modelName", "private-hd");
    private static final List<String> SELECTOR = List.of("1", "chosen");
    private final GraphValidator validator = new GraphValidator();

    @Test
    void legacyGraphsRetainOriginalInputsButSelectorsCannotRunWithoutPolicy() {
        var graph = chain();
        var contract = InvocationContract.from(graph);
        assertThat(contract.configured()).isFalse();
        assertThat(contract.config(VERSION, null, ALL)).isEqualTo(Map.of("mode", "legacy"));
        var inputs = Map.<String, Object>of("query", "text", "parameters", Map.of("custom", 5));
        assertThat(contract.normalize(inputs, VERSION, ALL)).isEqualTo(inputs);
        assertThat(contract.bind(graph, inputs)).isSameAs(graph);
        graph.node("fixed").with("modelSelector", SELECTOR);
        invalid(graph);
    }

    @Test
    void configuredWithoutControlsDoesNotReenableLegacyControls() {
        var graph = chain();
        graph.startNode().with("invocation", Map.of("version", 1));
        var config = InvocationContract.from(graph).config(VERSION, null, ALL);
        assertThat(config).containsEntry("mode", "configured").containsEntry("fields", List.of());
    }

    @Test
    void filtersChoicesWithoutLeakingResourcesAndPinsEntryVersionAndEnabledChoices() {
        var graph = video();
        var contract = InvocationContract.from(graph);
        var config = contract.config(VERSION, "video", ALL);
        assertThat(config).containsEntry("mode", "configured").containsEntry("schemaVersion", 1);
        assertThat(JsonUtils.toJson(config)).contains("高清", "标准", "8 秒")
                .doesNotContain("private-", "modelId", "modelPolicies", "providerName", "hidden");
        assertThat(((List<?>) config.get("fields")).getFirst()).asString().contains("chosen");
        assertThat(contract.candidates()).hasSize(2).allSatisfy(candidate -> {
            assertThat(candidate.type()).isEqualTo("VIDEO");
            assertThat(candidate.nodes()).containsExactly(graph.node("generate"), graph.node("dedicated"));
        });
        var request = Map.<String, Object>of("entry", "video", "configRevision", config.get("revision"),
                "parameters", Map.of("chosen", "hd"));
        assertThat(contract.normalize(request, VERSION, ALL)).containsEntry("chosen", "hd");
        error("config_changed", () -> contract.normalize(request, "snapshot-8", ALL));
        error("config_changed", () -> contract.normalize(
                Map.of("configRevision", config.get("revision")), VERSION, ALL));
        Predicate<InvocationContract.Candidate> noNormal = choice -> choice.key().equals("hd");
        var restricted = contract.config(VERSION, "video", noNormal);
        assertThat(JsonUtils.toJson(restricted)).doesNotContain("标准", "normal").contains("高清");
        error("config_changed", () -> contract.normalize(request, VERSION, noNormal));
        error("model_unavailable", () -> contract.normalize(Map.of(), VERSION, noNormal));
        error("model_unavailable", () -> contract.normalize(Map.of("chosen", "normal"), VERSION, noNormal));
        error("invalid_parameter", () -> contract.normalize(Map.of("chosen", "private-id"), VERSION, ALL));
    }

    @Test
    void normalizesEnvelopeDefaultsAndHistoryAndSeedsStartAliasesWithTypedValues() {
        var graph = video();
        var contract = InvocationContract.from(graph);
        var attachments = List.of(Map.of("artifactId", "123"));
        var data = Map.of("parameters", Map.of("duration", 8, "chosen", "hd", "prompt", "sea", "hidden", "ok",
                        "generationMode", "IMAGE_TO_VIDEO", "junk", "secret", "tenant_id", "forged"),
                "businessId", "studio-video", "attachments", attachments,
                "display", Map.of("tags", List.of(Map.of("label", "chosen", "value", "过期展示"),
                        Map.of("label", "背景", "value", "海浪"))));
        var inputs = contract.normalize(Map.of("data", data, "query", "q", "_chat_history_managed", true,
                "tenant_id", "not-authorized", "_memory_owner_id", "abc", "unknown", "junk"), VERSION, ALL);
        assertThat(inputs).containsEntry("duration", 8).containsEntry("chosen", "hd")
                .containsEntry("attachments", attachments).containsEntry("hidden", "ok")
                .containsEntry("_chat_history_managed", true).containsEntry("query", "q")
                .containsEntry("configRevision", contract.config(VERSION, null, ALL).get("revision"))
                .doesNotContainKeys("data", "unknown", "tenant_id", "_memory_owner_id");
        assertThat(inputs.get("parameters")).isEqualTo(Map.of("duration", 8, "chosen", "hd", "hidden", "ok",
                "prompt", "sea", "generationMode", "IMAGE_TO_VIDEO"));
        assertThat(JsonUtils.toJson(inputs.get("display")))
                .contains("8 秒", "高清", "海浪").doesNotContain("过期展示", "private-");
        var context = ExecutionContext.start(inputs, "conversation", null);
        var result = new StartNodeExecutor().execute(graph.startNode(), context);
        assertThat(result.getOutputs()).containsEntry("duration", 8).containsEntry("chosen", "hd");
        assertThat(context.getPool().get("var.duration")).isEqualTo(8);
        assertThat(context.getPool().get("sys.chosen")).isEqualTo("hd");
    }

    @Test
    void rejectsTopLevelShadowingMalformedEnvelopesAndExplicitNull() {
        var contract = InvocationContract.from(video());
        for (Map<String, Object> invalid : List.<Map<String, Object>>of(
                Map.of("data", "raw"), Map.of("parameters", 8), Map.of("chosen", Map.of("modelId", "private-id")),
                Map.of("duration", 5, "parameters", Map.of("duration", 8)),
                Map.of("duration", 5, "data", Map.of("duration", 8)),
                Map.of("parameters", Map.of("duration", 5), "data", Map.of("parameters", Map.of("duration", 8))),
                Map.of("duration", "8"), Map.of("duration", 6), Map.of("duration", Double.NaN),
                Map.of("chosen", "hd", "data", Map.of("parameters", Map.of("chosen", "normal"))))) {
            error("invalid_parameter", () -> contract.normalize(invalid, VERSION, ALL));
        }
        var explicitNull = new HashMap<String, Object>();
        explicitNull.put("duration", null);
        error("invalid_parameter", () -> contract.normalize(explicitNull, VERSION, ALL));
        assertThat(contract.normalize(Map.of("duration", 8, "parameters", Map.of("duration", 8L)), VERSION, ALL))
                .containsEntry("duration", 8L);
    }

    @Test
    void appliesTypedLimitsOnlyDefaultsAbsentValuesAndPreservesZeroFalseAndUnicode() {
        var graph = chain();
        var amount = field("amount", "number", "number");
        amount.putAll(Map.of("min", 0, "max", 2, "defaultValue", 1));
        var caption = field("caption", "string", "text");
        caption.putAll(Map.of("required", true, "maxLength", 3));
        var active = field("active", "boolean", "switch");
        active.put("defaultValue", true);
        graph.startNode().with("invocation", Map.of("version", 1)).with("variables", List.of(caption, amount, active));
        var contract = InvocationContract.from(graph);
        assertThat(contract.normalize(Map.of("caption", "🌊海"), VERSION, ALL))
                .containsEntry("amount", 1).containsEntry("active", true);
        assertThat(contract.normalize(Map.of("caption", "海", "amount", 0, "active", false), VERSION, ALL))
                .containsEntry("amount", 0).containsEntry("active", false);
        for (var invalid : List.<Map<String, Object>>of(Map.of(), Map.of("caption", " "), Map.of("caption", "海浪声音"),
                Map.of("caption", "q", "amount", 3), Map.of("caption", "q", "amount", -1),
                Map.of("caption", "q", "active", "false"))) {
            error("invalid_parameter", () -> contract.normalize(invalid, VERSION, ALL));
        }
    }

    @Test
    void bindsExecutionCopyToBothVideoShapesAndKeepsFixedNodesUnchanged() {
        var graph = video();
        validator.validate(graph);
        var original = JsonUtils.toJson(graph);
        var contract = InvocationContract.from(graph);
        var standard = contract.bind(graph, contract.normalize(Map.of(), VERSION, ALL));
        var quality = contract.bind(graph, contract.normalize(Map.of("chosen", "hd"), VERSION, ALL));
        for (var bound : List.of(quality, standard)) {
            validator.validate(bound);
            assertThat(InvocationContract.from(bound).configured()).isFalse();
            assertThat(JsonUtils.toJson(bound)).doesNotContain("modelPolicies", "modelSelector");
            assertThat(bound.node("fixed").get("modelId")).isEqualTo("original");
            assertThat(bound.node("generate").get("invocationBound")).isEqualTo(true);
            var expected = bound == quality ? HD : NORMAL;
            assertThat(bound.node("dedicated").get("model")).isEqualTo(expected);
            var inputs = (Map<?, ?>) bound.node("generate").get("inputs");
            assertThat(inputs.get("model")).isEqualTo(expected);
            assertThat(inputs.get("parameters")).isEqualTo(Map.of("duration", "{{#1.duration#}}"));
        }
        assertThat(JsonUtils.toJson(standard)).doesNotContain("private-hd");
        assertThat(JsonUtils.toJson(quality)).doesNotContain("private-id");
        assertThat(JsonUtils.toJson(graph)).isEqualTo(original);
    }

    @Test
    void bindsInlineAgentAndLlmAndPreservesSettingsAndImagePluginInputs() {
        var settings = Map.of("temperature", 0.4);
        var llm = NodeDef.of("writer", NodeType.LLM).with("modelSelector", SELECTOR)
                .with("model", Map.of("completionParams", settings));
        var inline = NodeDef.of("assistant", NodeType.AGENT).with("modelSelector", SELECTOR);
        var graph = configured("LLM", llm, inline);
        validator.validate(graph);
        var contract = InvocationContract.from(graph);
        var bound = contract.bind(graph, contract.normalize(Map.of("chosen", "hd"), VERSION, ALL));
        validator.validate(bound);
        assertThat(bound.node("assistant").get("model")).isEqualTo(HD);
        assertThat(bound.node("writer").get("model")).isEqualTo(Map.of("completionParams", settings,
                "providerName", "private-provider", "modelName", "private-hd"));
        var image = configured("IMAGE", connector("media.image"));
        validator.validate(image);
        var images = InvocationContract.from(image);
        var run = images.bind(image, images.normalize(Map.of(), VERSION, ALL));
        assertThat(((Map<?, ?>) run.node("generate").get("inputs")).get("model")).isEqualTo(NORMAL);
        validator.validate(run);
    }

    @Test
    void rejectsInvalidSourcesAndAttemptsToOverrideBoundModels() {
        invalid(configured("LLM"));
        invalid(configured("LLM", connector("media.image")));
        invalid(configured("LLM", NodeDef.of("agent", NodeType.AGENT)
                .with("agentSource", "AUTO").with("modelSelector", SELECTOR)));
        invalid(configured("LLM", NodeDef.of("wrong", NodeType.END).with("modelSelector", SELECTOR)));
        for (var bad : List.of(List.of("start", "chosen"), List.of("1", "hidden"), List.of("1", "duration"),
                List.of("1", "other"), List.of("1", "chosen", "id"))) {
            var graph = video();
            graph.node("generate").with("modelSelector", bad);
            invalid(graph);
        }
        var conflict = video();
        conflict.node("dedicated").with("model", NORMAL);
        invalid(conflict);
        var digitalHuman = video();
        digitalHuman.node("generate").with("inputs", Map.of("prompt", "p",
                "parameters", Map.of("videoModelId", "{{#1.hidden#}}")));
        invalid(digitalHuman);
        var overlay = video();
        overlay.node("generate").with("inputField", "model").with("inputText", "{{#1.hidden#}}");
        invalid(overlay);
        var settings = video();
        settings.node("generate").with("inputs", Map.of("prompt", "p", "model", NORMAL));
        invalid(settings);
        var hidden = video();
        hidden.startNode().getMapList("variables").getFirst().put("ui", Map.of("exposed", false));
        invalid(hidden);
    }

    @Test
    void rejectsInvalidModelPolicyLocatorsAndDuplicateKeys() {
        for (var bad : List.of(Map.of("modelId", "provider::name"), Map.of("modelId", "{{#1.x#}}"),
                Map.of("providerName", "vendor"), Map.of("modelId", "id", "apiKey", "secret"),
                Map.of("modelId", "id", "providerName", "vendor", "modelName", "model"))) {
            var graph = video();
            graph.startNode().with("invocation", policy(bad));
            invalid(graph);
        }
        var duplicate = video();
        duplicate.startNode().with("invocation", Map.of("version", 1, "modelPolicies", Map.of("v", List.of(
                Map.of("key", "normal", "label", "标准", "ref", NORMAL),
                Map.of("key", "normal", "label", "高清", "ref", HD)))));
        invalid(duplicate);
    }

    @Test
    void rejectsInvalidSchemaBeforePublication() {
        for (var name : List.of("query", "tenant_id", "user_id", "_memory_owner_id", "parameters", "triggers",
                "attachments", "other.key", "configRevision", "toString", "workflow_run_id")) {
            var graph = video();
            graph.startNode().getMapList("variables").get(1).put("name", name);
            invalid(graph);
        }
        for (var patch : List.of(Map.of("defaultValue", 7), Map.of("defaultValue", "8"), Map.of("min", 9),
                Map.of("type", "boolean"), Map.of("name", "chosen"), Map.of("id", "v"),
                Map.of("options", List.of(Map.of("value", 5, "label", "5"), Map.of("value", 5.0, "label", "5s"))))) {
            var graph = video();
            graph.startNode().getMapList("variables").get(1).putAll(patch);
            invalid(graph);
        }
        var model = video();
        model.startNode().getMapList("variables").getFirst().remove("defaultValue");
        invalid(model);
        model.startNode().getMapList("variables").getFirst().put("required", true);
        var contract = InvocationContract.from(model);
        error("invalid_parameter", () -> contract.normalize(Map.of(), VERSION, ALL));
    }

    private static void error(String code, Runnable action) {
        assertThat(assertThrows(PlatformException.class, action::run).getCode()).isEqualTo(code);
    }

    private void invalid(WorkflowGraph graph) {
        error("invalid_invocation_config", () -> validator.validate(graph));
    }

    private static WorkflowGraph video() {
        return configured("VIDEO", connector("media.video"),
                NodeDef.of("dedicated", NodeType.VIDEO_GENERATION).with("modelSelector", SELECTOR).with("prompt", "wave"));
    }

    private static NodeDef connector(String id) {
        return NodeDef.of("generate", NodeType.CONNECTOR).with("provider", "plugin").with("actionId", "generate")
                .with("connectorId", id).with("modelSelector", SELECTOR)
                .with("inputs", Map.of("prompt", "ocean", "parameters", Map.of("duration", "{{#1.duration#}}")));
    }

    private static Map<String, Object> field(String name, String type, String control) {
        return new HashMap<>(Map.of("name", name, "type", type, "ui", Map.of("control", control, "exposed", true)));
    }

    private static Map<String, Object> policy(Map<?, ?> ref) {
        return Map.of("version", 1, "modelPolicies", Map.of("v", List.of(
                Map.of("key", "normal", "label", "标准", "ref", ref),
                Map.of("key", "hd", "label", "高清", "ref", HD))));
    }

    private static WorkflowGraph configured(String type, NodeDef... nodes) {
        var graph = chain(nodes);
        var model = field("chosen", "string", "model");
        model.putAll(Map.of("id", "v", "modelType", type, "defaultValue", "normal"));
        var duration = field("duration", "number", "select");
        duration.putAll(Map.of("id", "d", "defaultValue", 5, "options",
                List.of(Map.of("label", "5 秒", "value", 5), Map.of("label", "8 秒", "value", 8))));
        graph.startNode().with("invocation", policy(NORMAL))
                .with("variables", List.of(model, duration, Map.of("name", "hidden")));
        return graph;
    }

    private static WorkflowGraph chain(NodeDef... nodes) {
        var graph = new WorkflowGraph().addNode(NodeDef.of("1", NodeType.START))
                .addNode(NodeDef.of("fixed", NodeType.LLM).with("modelId", "original"))
                .addEdge(EdgeDef.of("1", "fixed"));
        String last = "fixed";
        for (var node : nodes) {
            graph.addNode(node).addEdge(EdgeDef.of(last, node.getId()));
            last = node.getId();
        }
        return graph.addNode(NodeDef.of("end", NodeType.END)).addEdge(EdgeDef.of(last, "end"));
    }
}
