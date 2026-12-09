package io.aigoodle.workflow.node.builtin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.chat.MessageRole;
import io.aigoodle.knowledge.retrieve.RetrievedSegment;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.model.entity.PromptTemplateEntity;
import io.aigoodle.model.runtime.ModelClient;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.model.service.PromptTemplateService;
import io.aigoodle.workflow.engine.NodeExecutorRegistry;
import io.aigoodle.workflow.engine.WorkflowEngine;
import io.aigoodle.workflow.graph.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class KnowledgePromptRenderingTest {
    @ParameterizedTest
    @CsvSource({
        "false,false,false",
        "true,false,false",
        "false,true,false",
        "true,true,false",
        "false,false,true",
        "true,false,true",
        "false,true,true",
        "true,true,true"
    })
    void sendsRenderedKnowledgeContextToModel(boolean emptyRetrieval, boolean streaming, boolean savedTemplate) {
        String knowledgeId = "KNOWLEDGE_RETRIEVAL_089897fg8";
        var knowledge = mock(KnowledgeService.class);
        when(knowledge.retrieve(anyString(), eq(List.of("dataset")), any()))
                .thenReturn(
                        emptyRetrieval
                                ? List.of()
                                : List.of(
                                        RetrievedSegment.builder()
                                                .content("child")
                                                .parentContent("完整父段落")
                                                .build(),
                                        RetrievedSegment.builder()
                                                .content("第二段知识 $5\\path")
                                                .build()));
        var models = mock(ModelService.class);
        var client = mock(ModelClient.class);
        var spec = mock(ModelClient.Request.class);
        var response = mock(ModelClient.Result.class);
        AtomicReference<String> systemPrompt = new AtomicReference<>();
        when(models.getModelClient(anyString(), eq("m1"))).thenReturn(client);
        when(client.prompt()).thenReturn(spec);
        when(spec.messages(anyList())).thenAnswer(invocation -> {
            List<ChatMessage> messages = invocation.getArgument(0);
            systemPrompt.set(messages.stream()
                    .filter(message -> message.getRole() == MessageRole.SYSTEM)
                    .findFirst()
                    .orElseThrow()
                    .getTextContent());
            return spec;
        });
        when(spec.call()).thenReturn(response);
        when(response.content()).thenReturn("answer");
        var chatModel = mock(io.aigoodle.ai.chat.ChatModel.class);
        when(models.getChatModel(anyString(), eq("m1"))).thenReturn(chatModel);
        when(chatModel.stream(anyList(), anyList(), nullable(io.aigoodle.ai.chat.ChatOptions.class)))
                .thenAnswer(invocation -> {
                    List<ChatMessage> prompt = invocation.getArgument(0);
                    systemPrompt.set(prompt.stream()
                            .filter(message -> message.getRole() == MessageRole.SYSTEM)
                            .findFirst()
                            .orElseThrow()
                            .getTextContent());
                    return reactor.core.publisher.Flux.empty();
                });
        String template = "按知识回答：<content>{{#" + knowledgeId + ".result[].text#}}</content>，没有就说不知道";
        var prompts = mock(PromptTemplateService.class);
        var storedPrompt = new PromptTemplateEntity();
        storedPrompt.setContent(template);
        when(prompts.get(anyString(), eq("saved"))).thenReturn(storedPrompt);
        var graph = new WorkflowGraph();
        graph.addNode(NodeDef.of("start", NodeType.START));
        graph.addNode(NodeDef.of(knowledgeId, NodeType.KNOWLEDGE_RETRIEVAL)
                .with("dataset", Map.of("datasets", List.of(Map.of("id", "dataset")))));
        graph.addNode(NodeDef.of("llm", NodeType.LLM)
                .with("modelId", "m1")
                .with("systemPrompt", Map.of("id", "prompt_template", "role", "system", "text", template))
                .with("userPrompt", Map.of("text", "{{#sys.query#}}")));
        if (savedTemplate) graph.node("llm").with("systemPromptTemplateId", "saved");
        graph.addNode(NodeDef.of("end", NodeType.END));
        graph.addEdge(EdgeDef.of("start", knowledgeId));
        graph.addEdge(EdgeDef.of(knowledgeId, "llm"));
        graph.addEdge(EdgeDef.of("llm", "end"));
        var engine = new WorkflowEngine(new NodeExecutorRegistry(List.of(
                new StartNodeExecutor(),
                new KnowledgeRetrievalNodeExecutor(knowledge),
                new LlmNodeExecutor(models, prompts),
                new EndNodeExecutor())));

        var result = engine.run(
                graph,
                Map.of("query", "用户问题", "unrelated", "不应出现在下游输入"),
                null,
                null,
                streaming ? new io.aigoodle.workflow.chat.ChatStreamSink(token -> {}) : null);

        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(systemPrompt.get())
                .isEqualTo(
                        "按知识回答：<content>" + (emptyRetrieval ? "" : "完整父段落\n\n第二段知识 $5\\path") + "</content>，没有就说不知道");
        assertThat(systemPrompt.get()).doesNotContain("{{#");
        var llmInputs = result.getSteps().stream()
                .filter(step -> "llm".equals(step.getNodeId()))
                .findFirst()
                .orElseThrow()
                .getInputs();
        assertThat(llmInputs).containsOnlyKeys("model", "messages");
        assertThat(llmInputs.get("messages"))
                .isEqualTo(List.of(
                        Map.of("role", "system", "content", systemPrompt.get()),
                        Map.of("role", "user", "content", "用户问题")));
        assertThat(io.aigoodle.common.util.JsonUtils.toJson(llmInputs))
                .doesNotContain("unrelated", "{{#", "configuration");
        var retrievalInputs = result.getSteps().stream()
                .filter(step -> knowledgeId.equals(step.getNodeId()))
                .findFirst()
                .orElseThrow()
                .getInputs();
        assertThat(retrievalInputs).containsOnlyKeys("query", "datasetIds", "topK");
        assertThat(retrievalInputs).containsEntry("query", "用户问题");
    }
}
