package io.aigoodle.model.adapter.agentscope;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.model.runtime.ModelClient;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class AgentScopeModelAdapterTest {
    @Test
    void terminalUsageAndMetadataAreCollectedFromTheSameSingleSubscription() {
        var calls = new AtomicInteger();
        var sdk = new io.agentscope.core.model.Model() {
            public String getModelName() {
                return "sdk";
            }

            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return Flux.defer(() -> {
                    calls.incrementAndGet();
                    assertEquals("hello", messages.getLast().getTextContent());
                    return Flux.just(
                            io.agentscope.core.model.ChatResponse.builder()
                                    .content(List.of(io.agentscope.core.message.TextBlock.builder()
                                            .text("answer")
                                            .build()))
                                    .build(),
                            io.agentscope.core.model.ChatResponse.builder()
                                    .id("provider-response")
                                    .content(List.of())
                                    .metadata(Map.of("requestId", "request"))
                                    .usage(io.agentscope.core.model.ChatUsage.builder()
                                            .inputTokens(12)
                                            .outputTokens(3)
                                            .cachedTokens(4)
                                            .reasoningTokens(1)
                                            .build())
                                    .finishReason("stop")
                                    .build());
                });
            }
        };
        var reply = ModelClient.create(AgentScopeModelAdapter.chat(sdk))
                .prompt()
                .user("hello")
                .call();
        assertEquals("answer", reply.content());
        assertEquals(15, reply.chatResponse().getUsage().getTotalTokens());
        assertEquals(4, reply.chatResponse().getUsage().getCachedTokens());
        assertEquals(1, calls.get());
        assertEquals("provider-response", reply.chatResponse().getId());
        assertEquals("request", reply.chatResponse().getMetadata().get("requestId"));
    }

    @Test
    void richContentAndReasoningMetadataRoundTripWithoutFrameworkObjectsInTheContract() {
        var thinking = io.agentscope.core.message.ThinkingBlock.builder()
                .thinking("reason")
                .metadata(Map.of("reasoningDetails", List.of(Map.of("type", "reasoning.encrypted", "data", "opaque"))))
                .build();
        var use = io.agentscope.core.message.ToolUseBlock.builder()
                .id("call")
                .name("lookup")
                .input(Map.of("query", "facts"))
                .content("{\"query\":\"facts\"}")
                .metadata(Map.of("thoughtSignature", "signed"))
                .build();
        var sdk = io.agentscope.core.message.Msg.builder()
                .id("msg")
                .name("assistant")
                .role(io.agentscope.core.message.MsgRole.ASSISTANT)
                .content(List.of(thinking, use))
                .metadata(Map.of("tenant", "t"))
                .build();
        var platform = AgentScopeModelAdapter.fromSdk(sdk);
        assertInstanceOf(ThinkingBlock.class, platform.getContent().getFirst());
        assertInstanceOf(StructuredBlock.class, platform.getContent().getLast());
        assertEquals(
                JsonUtils.readTree(JsonUtils.toJson(sdk)),
                JsonUtils.readTree(JsonUtils.toJson(AgentScopeModelAdapter.toSdk(platform))));
    }

    @Test
    void anIndependentPlatformBackendReceivesSdkStructuredOutputAndToolPolicies() {
        ChatModel independent = new ChatModel() {
            public String getModelName() {
                return "alternate";
            }

            public boolean supportsNativeStructuredOutput() {
                return true;
            }

            public Flux<ChatResponse> stream(List<ChatMessage> messages, List<ToolSchema> tools, ChatOptions options) {
                assertEquals(
                        OutputFormat.Type.JSON_SCHEMA,
                        options.getResponseFormat().getType());
                assertEquals("lookup", options.getToolChoice().toolName());
                assertEquals(2, options.getExecutionConfig().getMaxAttempts());
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("{}").build()))
                        .build());
            }
        };
        var options = ChatOptions.builder()
                .responseFormat(OutputFormat.builder()
                        .type(OutputFormat.Type.JSON_SCHEMA)
                        .name("answer")
                        .schema(Map.of("type", "object", "properties", Map.of()))
                        .strict(true)
                        .build())
                .toolChoice(new ToolSelection(ToolSelection.Mode.NAMED, "lookup"))
                .executionConfig(ExecutionOptions.builder()
                        .timeout(java.time.Duration.ofSeconds(12))
                        .maxAttempts(2)
                        .build())
                .build();
        var sdk = AgentScopeModelAdapter.toSdk(independent);
        assertTrue(sdk.supportsNativeStructuredOutput());
        assertEquals(
                "{}",
                ((io.agentscope.core.message.TextBlock)
                                sdk.stream(List.of(), List.of(), AgentScopeModelAdapter.toSdk(options))
                                        .blockLast()
                                        .getContent()
                                        .getFirst())
                        .getText());
    }

    @Test
    void platformMessagesSerializeAndDeserializeUsingOnlyPlatformTypes() throws Exception {
        var message = ChatMessage.builder()
                .role(MessageRole.USER)
                .content(List.of(
                        TextBlock.builder().text("question").build(),
                        StructuredBlock.builder()
                                .type("image")
                                .data(Map.of("url", "https://example.invalid/image.png"))
                                .build()))
                .build();
        var encoded = JsonUtils.toJson(message);
        assertFalse(encoded.contains("agentscope"));
        var decoded = JsonUtils.mapper().readValue(encoded, ChatMessage.class);
        assertEquals(message, decoded);
    }
}
