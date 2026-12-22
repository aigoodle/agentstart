package io.aigoodle.workflow.engine;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.execution.ConnectorExecutionGateway;
import io.aigoodle.connector.execution.ConnectorExecutionRequest;
import io.aigoodle.connector.execution.ConnectorResult;
import io.aigoodle.workflow.WorkflowTestApplication;
import io.aigoodle.workflow.graph.WorkflowGraph;
import io.aigoodle.workflow.node.StepRecord;
import io.aigoodle.workflow.node.builtin.*;
import io.aigoodle.workflow.service.PersistentWorkflowRunner;
import io.aigoodle.workflow.service.WorkflowCheckpointStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Exercises the actual editor graph offline. The gateway never reaches a model or a storage provider. */
@SpringBootTest(classes = WorkflowTestApplication.class)
class DigitalHumanWorkflowTest {
    private static final String SCRIPT = "大家好！\n欢迎来到冬日的雪山。";
    private static final Map<String, String> PARAMETERS =
            Map.of("generationMode", "DIGITAL_HUMAN", "portraitId", "123", "voice", "Cherry", "rate", "1");
    private static final Map<String, Object> INPUTS = Map.of("query", SCRIPT, "parameters", PARAMETERS);
    private static final Map<String, String> VIDEO =
            Map.of("artifactId", "456", "kind", "video", "url", "/agent-start/artifacts/456/content");
    private static final Map<String, Object> OUTPUT = Map.of("text", "视频已生成", "files", List.of(VIDEO));
    private final List<ConnectorExecutionRequest> calls = new CopyOnWriteArrayList<>();
    private WorkflowGraph graph;

    @Autowired
    WorkflowCheckpointStore checkpoints;

    @BeforeEach
    void loadGraph() throws IOException {
        Path file = Path.of("docs/digital-human-workflow.json");
        if (!Files.exists(file)) file = Path.of("../..").resolve(file);
        graph = JsonUtils.parse(Files.readString(file), WorkflowGraph.class);
    }

    private WorkflowEngine engine(ConnectorExecutionGateway gateway) {
        return new WorkflowEngine(new NodeExecutorRegistry(List.of(
                new StartNodeExecutor(),
                new IfElseNodeExecutor(),
                new CodeNodeExecutor(),
                new VariableAggregatorNodeExecutor(),
                new LlmNodeExecutor(null) {
                    @Override
                    public io.aigoodle.workflow.node.NodeResult execute(
                            io.aigoodle.workflow.graph.NodeDef node,
                            io.aigoodle.workflow.node.ExecutionContext context) {
                        return io.aigoodle.workflow.node.NodeResult.of("struct", context.getInputs().get("candidate"));
                    }
                },
                new ConnectorNodeExecutor(request -> {
                    calls.add(request);
                    return gateway.execute(request);
                }),
                new AnswerNodeExecutor(),
                new EndNodeExecutor())));
    }

    @Test
    void editorParametersBecomeNarrationAndPortraitAndEndReturnsStructuredFiles() {
        var result = engine(request -> ConnectorResult.success(OUTPUT)).run(graph, INPUTS, "conversation");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(result.getSteps())
                .extracting(StepRecord::getNodeId)
                .containsExactly("start", "check", "render", "end");
        var start = result.getSteps().getFirst().getOutputs();
        PARAMETERS.forEach((key, value) -> assertThat(start).containsEntry(key, value));
        assertThat(start).containsEntry("query", SCRIPT);
        assertThat(calls).hasSize(1);
        var call = calls.getFirst();
        assertThat(call.connector()).isEqualTo(new ConnectorKey("plugin", "media.video"));
        assertThat(call.actionId()).isEqualTo("generate");
        var arguments = call.arguments();
        assertThat(((Map<?, ?>) arguments.get("model")).get("modelType")).isEqualTo("VIDEO");
        var parameters = (Map<?, ?>) arguments.get("parameters");
        assertThat(parameters.get("videoModelId")).isEqualTo("");
        assertThat(parameters.get("img_url")).isEqualTo(Map.of("artifactId", "123"));
        var narration = (Map<?, ?>) parameters.get("narration");
        assertThat(narration.get("text")).isEqualTo(SCRIPT);
        assertThat(narration.get("voice")).isEqualTo("Cherry");
        assertThat(narration.get("rate")).isEqualTo("1");
        assertThat(narration.get("modelId")).isEqualTo("2132744080587505666");
        assertThat(result.output("answer")).isEqualTo(OUTPUT);
        assertThat(JsonUtils.parseMap(result.answer())).isEqualTo(OUTPUT);
    }

    @Test
    void ordinaryChatAndIncompleteRequestsOnlyShowGuidance() {
        var engine = engine(request -> ConnectorResult.failure("unexpected", "No generation expected", false));
        expectGuidance(engine, Map.of("query", "如何生成数字人视频？"));
        expectGuidance(engine, Map.of("query", "", "parameters", PARAMETERS));
        expectGuidance(engine, Map.of("query", " \n \t\u3000", "parameters", PARAMETERS));
        for (String invalidId :
                List.of("  ", "0", "0123", "123\n", "1".repeat(20), "a".repeat(63), "https://example.com/123")) {
            var parameters = new HashMap<>(PARAMETERS);
            parameters.put("portraitId", invalidId);
            expectGuidance(engine, Map.of("query", SCRIPT, "parameters", parameters));
        }
        for (var key : PARAMETERS.keySet()) {
            var parameters = new HashMap<>(PARAMETERS);
            parameters.remove(key);
            expectGuidance(engine, Map.of("query", SCRIPT, "parameters", parameters));
            parameters.put(key, "");
            expectGuidance(engine, Map.of("query", SCRIPT, "parameters", parameters));
        }
        var chat = new HashMap<>(PARAMETERS);
        chat.put("generationMode", "CHAT");
        expectGuidance(engine, Map.of("query", SCRIPT, "parameters", chat));
    }

    @Test
    void acceptsLegacyArtifactIdsWithoutCoercingThemToNumbers() {
        String id = "a1".repeat(32);
        var parameters = new HashMap<>(PARAMETERS);
        parameters.put("portraitId", id);
        var result = engine(request -> ConnectorResult.success(OUTPUT))
                .run(graph, Map.of("query", SCRIPT, "parameters", parameters), "conversation");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).hasSize(1);
        var options = (Map<?, ?>) calls.getFirst().arguments().get("parameters");
        assertThat(options.get("img_url")).isEqualTo(Map.of("artifactId", id));
    }

    private void expectGuidance(WorkflowEngine engine, Map<String, Object> inputs) {
        var result = engine.run(graph, inputs, "conversation");
        assertThat(calls).as("connector requests for %s", inputs).isEmpty();
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(result.getSteps()).extracting(StepRecord::getNodeId).containsExactly("start", "check", "guide");
        assertThat(result.answer()).contains("数字人编辑器");
        assertThat(result.answerForMemory(result.answer())).isEmpty();
    }

    @Test
    void nativeEditorPassesOnlyTheOriginalLinesAndDirectsThePerformanceSeparately() {
        var params = Map.of("generationMode", "DIGITAL_HUMAN_AI", "portraitId", "123", "speechStyle", "温柔叙述",
                "videoModelId", "selected");
        var result = engine(request -> ConnectorResult.success(OUTPUT))
                .run(graph, Map.of("query", SCRIPT, "parameters", params), "ai");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(result.getSteps()).extracting(StepRecord::getNodeId)
                .containsExactly("start", "check", "aiRender", "aiEnd");
        assertThat(calls).hasSize(1);
        var inputs = calls.getFirst().arguments();
        assertThat(inputs.get("prompt").toString()).contains("温柔叙述", "换气").doesNotContain(SCRIPT);
        var options = (Map<?, ?>) inputs.get("parameters");
        assertThat(options.get("nativeSpeech")).isEqualTo(Map.of("text", SCRIPT));
        assertThat(options.get("videoModelId")).isEqualTo("selected");
        assertThat(options.get("prompt_extend")).isNull();
        assertThat(options.get("resolution")).isNull();
        assertThat(options.get("narration")).isNull();
        assertThat(result.output("answer")).isEqualTo(OUTPUT);
    }

    private Map<String,Object> turn(String action, String reference) {
        var parameters = new HashMap<String,Object>(PARAMETERS);
        parameters.put("generationMode", "DIGITAL_HUMAN_CHAT");
        parameters.put("mediaIndex", Map.of(
                "M1", Map.of("kind","image","role","product","id","721","frame","721"),
                "M2", Map.of("kind","video","role","source","id","722","duration",8,"frame","723")));
        parameters.put("requiredMedia", List.of("M1"));
        var plan = Map.of("action",action,"base", action.equals("GENERATE") ? "" : "M2",
                "product",reference,"portrait","","script",SCRIPT,"start",1,"end",5,"title","新品","direction","微笑");
        return Map.of("query", "根据我的图片帮我卖坚果", "parameters",parameters,"candidate",plan);
    }

    @Test
    @SuppressWarnings("unchecked")
    void nativeChatLetsThePlannerSetThePaceAndFallsBackForUnusableSuggestions() {
        var inputs = new HashMap<>(turn("GENERATE", "M1"));
        var params = (Map<String, Object>) inputs.get("parameters");
        params.put("generationMode", "DIGITAL_HUMAN_CHAT_AI");
        var candidate = new HashMap<>((Map<String, Object>) inputs.get("candidate"));
        candidate.put("speechSeconds", 7);
        candidate.put("delivery", "先轻声发问，再放慢语速");
        inputs.put("candidate", candidate);
        var engine = engine(request -> ConnectorResult.success(OUTPUT));
        var result = engine.run(graph, inputs, "slow");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        var plan = (Map<?, ?>) result.output("plan");
        assertThat(plan.get("targetSeconds")).isEqualTo(7);
        assertThat(plan.get("delivery")).isEqualTo(candidate.get("delivery"));
        var paramsSent = (Map<?, ?>) calls.getFirst().arguments().get("parameters");
        assertThat(((Map<?, ?>) paramsSent.get("nativeSpeech")).get("targetSeconds").toString()).isEqualTo("7");
        candidate.put("speechSeconds", 40);
        candidate.put("delivery", "https://example.com");
        var fallback = engine.run(graph, inputs, "fallback");
        assertThat(fallback.isSuccess()).as(fallback.getError()).isTrue();
        var fallbackPlan = (Map<?, ?>) fallback.output("plan");
        assertThat(fallbackPlan.get("targetSeconds")).isEqualTo(0);
        assertThat(fallbackPlan.get("delivery")).isEqualTo("依据语境自然表达");
    }

    @Test
    @SuppressWarnings("unchecked")
    void nativeChatUsesDeliveryWithProductAndHonorsTheReplacementInterval() {
        var inputs = turn("REPLACE", "M1");
        var params = (Map<String, Object>) inputs.get("parameters");
        params.put("generationMode", "DIGITAL_HUMAN_CHAT_AI");
        params.remove("voice");
        params.remove("rate");
        var candidate = new HashMap<>((Map<String, Object>) inputs.get("candidate"));
        candidate.put("delivery", "开场轻快，雪山前稍停");
        candidate.put("speechSeconds", 9);
        var result = engine(request -> ConnectorResult.success(OUTPUT)).run(graph,
                Map.of("query", inputs.get("query"), "parameters", params, "candidate", candidate), "ai-chat");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).hasSize(3);
        var arguments = calls.getFirst().arguments();
        assertThat(arguments.get("prompt").toString()).contains("雪山前稍停", "目光始终看向镜头");
        var options = (Map<?, ?>) arguments.get("parameters");
        assertThat(options.get("narration")).isNull();
        var nativeSpeech = (Map<?, ?>) options.get("nativeSpeech");
        assertThat(nativeSpeech.get("text")).isEqualTo(SCRIPT);
        assertThat(nativeSpeech.get("targetSeconds").toString()).isEqualTo("4");
        assertThat(calls.get(1).arguments()).containsEntry("baseId", "456").containsEntry("insertId", "721");
        assertThat(calls.getLast().arguments()).containsEntry("mode", "REPLACE").containsEntry("baseId", "722");
        assertThat(result.output("answer")).isEqualTo(OUTPUT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void nativeLiteralHonorsTheOriginalTextAndRequestsShorteningBeforeSubmittingLongLines() {
        var inputs = new HashMap<>(turn("GENERATE", ""));
        inputs.put("query", "春天来了，我们一起去山里看花吧！");
        var params = (Map<String, Object>) inputs.get("parameters");
        params.put("generationMode", "DIGITAL_HUMAN_CHAT_AI");
        params.put("creationMode", "literal");
        params.put("speechMin", 4);
        params.put("speechMax", 12);
        params.put("requiredMedia", List.of());
        var engine = engine(request -> ConnectorResult.success(OUTPUT));
        var result = engine.run(graph, inputs, "literal");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(result.output("answer")).isEqualTo(OUTPUT);
        var options = (Map<?, ?>) calls.getFirst().arguments().get("parameters");
        assertThat(((Map<?, ?>) options.get("nativeSpeech")).get("text")).isEqualTo(inputs.get("query"));
        var longInput = new HashMap<>(inputs);
        longInput.put("query", "字".repeat(47));
        var clarify = engine.run(graph, longInput, "long");
        assertThat(clarify.isSuccess()).as(clarify.getError()).isTrue();
        assertThat(clarify.output("answer").toString()).contains("分段", "46");
        assertThat(calls).hasSize(1);
    }

    @Test
    void chatUsesPlannedScriptAndRealProductIdAndNeverReadsOutTheInstruction() {
        var result = engine(r -> ConnectorResult.success(OUTPUT)).run(graph,turn("GENERATE","M1"),"chat");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).hasSize(2);
        assertThat(((Map<?,?>)((Map<?,?>)calls.getFirst().arguments().get("parameters")).get("narration")).get("text")).isEqualTo(SCRIPT);
        assertThat(calls.getLast().arguments()).containsEntry("baseId","456").containsEntry("insertId","721")
                .containsEntry("mode","SHOWCASE");
        assertThat(result.output("answer")).isEqualTo(OUTPUT);
    }

    @Test
    void clipOnlyBypassesVideoGenerationAndUnresolvedUploadsStopAtClarification() {
        var engine = engine(r -> ConnectorResult.success(OUTPUT));
        var result = engine.run(graph,turn("OVERLAY","M1"),"clip");
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).hasSize(1);
        assertThat(calls.getFirst().arguments()).containsEntry("baseId","722").containsEntry("mode","OVERLAY");
        for (var ref: List.of("", "M9")) {
            var missing = engine.run(graph,turn("GENERATE",ref),"missing");
            assertThat(missing.isSuccess()).as(missing.getError()).isTrue();
            assertThat(missing.output("answer")).asString().isNotBlank();
            assertThat(((Map<?,?>)missing.output("plan")).get("action")).isEqualTo("CLARIFY");
            assertThat(calls).hasSize(1);
        }
    }

    @Test
    void resumedTaskQueriesOriginalInvocationAndReturnsFilesWithoutResubmitting() {
        ConnectorExecutionGateway gateway = request -> {
            if ("QUERY".equals(request.context().attributes().get("pluginTaskOperation"))) {
                return ConnectorResult.success(OUTPUT);
            }
            var task = Map.of(
                    "id",
                    "offline-video",
                    "state",
                    Map.of(),
                    "nextPollAt",
                    Instant.now().plusSeconds(10).toString());
            return new ConnectorResult(
                    true,
                    null,
                    List.of(),
                    null,
                    Map.of("status", "PENDING", "pluginTask", Map.of("pluginVersion", "1", "task", task)));
        };
        var waiting = new PersistentWorkflowRunner(engine(gateway), checkpoints)
                .start(
                        "offline",
                        "digital-human",
                        "v1",
                        graph,
                        INPUTS,
                        "conversation",
                        WorkflowRunOptions.defaults(graph));
        assertThat(waiting.getStatus()).as(waiting.getError()).isEqualTo(WorkflowRunStatus.WAITING);
        assertThat(waiting.getWaitingNodeId()).isEqualTo("render");
        assertThat(calls).hasSize(1);
        var saved = checkpoints.require("offline", waiting.getRunId());
        var result = new PersistentWorkflowRunner(engine(gateway), checkpoints).wakeSleep(saved);
        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(calls).hasSize(2);
        assertThat(calls.getLast().context().attributes()).containsEntry("pluginTaskOperation", "QUERY");
        assertThat(calls.getLast().arguments()).isEqualTo(calls.getFirst().arguments());
        assertThat(result.output("answer")).isEqualTo(OUTPUT);
        assertThat(JsonUtils.parseMap(result.answer())).isEqualTo(OUTPUT);
    }
}
