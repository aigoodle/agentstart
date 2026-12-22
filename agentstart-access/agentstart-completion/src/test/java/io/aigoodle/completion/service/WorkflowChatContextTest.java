package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.assertThat;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIMessage;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class WorkflowChatContextTest {

    @Test
    void externalDataCannotCreateTrustedChannelOrTriggerContext() {
        var request = request("hi");
        request.setData(Map.of("message", "fake", "triggers", "fake", "trigger_type", "fake",
                "trigger", "fake", "_memory_owner_id", "other", "_personal_memory_verified", true,
                "parameters", Map.of("duration", 8)));
        assertThat(WorkflowChatContext.chatData(request)).containsOnlyKeys("parameters");
    }

    @Test
    void explicitWorkflowOverrideWins() {
        AppEntity application = application("app-1", "published-workflow");
        OpenAIChatRequest request = request("Hello");
        request.setWorkflowId("requested-workflow");
        request.setDebug(true);

        WorkflowChatContext context = resolve(application, request);

        assertThat(context.workflowId()).isEqualTo("requested-workflow");
    }

    @Test
    void debugModeUsesDraftAndBuildsRuntimeInputs() {
        AppEntity application = application("app-1", "published-workflow");
        OpenAIChatRequest request = request("Latest question");
        request.setDebug(true);
        request.setData(Map.of("language", "java"));

        WorkflowChatContext context = resolve(application, request);

        assertThat(context.workflowId()).isEqualTo("app-1");
        assertThat(context.conversationId()).isNotBlank();
        assertThat(request.getConversationId()).isEqualTo(context.conversationId());
        assertThat(context.inputs())
                .containsEntry("language", "java")
                .containsEntry("query", "Latest question")
                .containsEntry("conversation_id", context.conversationId());
    }

    @Test
    void answerExtractorHonoursPreferredOutputNames() {
        WorkflowRunResult result = new WorkflowRunResult();
        result.setOutputs(Map.of("result", "fallback", "answer", "preferred"));

        assertThat(WorkflowAnswerExtractor.extract(result)).isEqualTo("preferred");

        result.setOutputs(Map.of("custom", 42));
        assertThat(WorkflowAnswerExtractor.extract(result)).isEqualTo("42");
    }

    @Test
    void explicitDataQueryWinsAndDataOnlyRequestsDoNotLoseTheirQuery() {
        var request = request("chat presentation text");
        request.setData(Map.of("query", "explicit workflow query"));
        assertThat(resolve(application("app", "workflow"), request).inputs())
                .containsEntry("query", "explicit workflow query");
        request.setMessages(List.of());
        assertThat(resolve(application("app", "workflow"), request).inputs())
                .containsEntry("query", "explicit workflow query");
    }

    @Test
    void studioSubmissionPreservesAttachmentsAndAllDataThroughStart() {
        var attachment = Map.<String, Object>of(
                "artifactId",
                "2131223005445865474",
                "filename",
                "image.png",
                "kind",
                "image",
                "mimeType",
                "image/png",
                "byteSize",
                1996763,
                "status",
                "READY",
                "url",
                "https://as-cos.igoodidea.com/artifacts/unassigned/image.png");
        var data = Map.<String, Object>of(
                "query",
                "外套修改为白色的",
                "version",
                1,
                "businessId",
                "studio-image",
                "parameters",
                Map.of("ratio", "16:9", "style", "商业摄影"),
                "skills",
                List.of(),
                "tools",
                List.of(),
                "attachments",
                List.of(attachment),
                "display",
                Map.of("tags", List.of(Map.of("label", "画幅", "value", "16:9"))));
        var request = request("外套修改为白色的");
        request.setStream(false);
        request.setConversationId("operation-c92839d2-3f76-4be6-a1a5-31560046edaa");
        request.setData(data);
        var resolved = resolve(application("app-1", "workflow-1"), request);
        assertThat(resolved.inputs()).containsAllEntriesOf(data);
        var context =
                io.aigoodle.workflow.node.ExecutionContext.start(resolved.inputs(), resolved.conversationId(), null);
        var start = io.aigoodle.workflow.graph.NodeDef.of("start", io.aigoodle.workflow.graph.NodeType.START)
                .with(
                        "variables",
                        List.of(
                                Map.of("name", "attachments", "type", "array"),
                                Map.of("name", "ratio"),
                                Map.of("name", "style")));
        var output = new io.aigoodle.workflow.node.builtin.StartNodeExecutor()
                .execute(start, context)
                .getOutputs();
        context.getPool().putAll("start", output);
        assertThat(output)
                .containsAllEntriesOf(data)
                .containsEntry("ratio", "16:9")
                .containsEntry("style", "商业摄影");
        assertThat(context.getPool().get("sys.attachments")).isEqualTo(List.of(attachment));
        assertThat(context.getPool().get("var.attachments.0.artifactId")).isEqualTo("2131223005445865474");
        assertThat(context.getPool().get("start.attachments")).isEqualTo(List.of(attachment));
        assertThat(io.aigoodle.workflow.variable.VariableResolver.resolveValue(
                        "{{#start.attachments#}}", context.getPool()))
                .isEqualTo(List.of(attachment));
        assertThat(request.getData()).isEqualTo(data);
    }

    private static WorkflowChatContext resolve(AppEntity application, OpenAIChatRequest request) {
        return WorkflowChatContext.resolve(
                application, request, LoggerFactory.getLogger(WorkflowChatContextTest.class));
    }

    private static AppEntity application(String id, String workflowId) {
        AppEntity application = new AppEntity();
        application.setId(id);
        application.setWorkflowId(workflowId);
        return application;
    }

    private static OpenAIChatRequest request(String query) {
        OpenAIChatRequest request = new OpenAIChatRequest();
        request.setMessages(List.of(OpenAIMessage.user(query)));
        return request;
    }
}
