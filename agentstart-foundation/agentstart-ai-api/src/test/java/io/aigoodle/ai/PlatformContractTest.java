package io.aigoodle.ai;

import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.ai.chat.*;
import io.aigoodle.ai.content.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

class PlatformContractTest {
    @Test
    void platformModelsRunWithoutEitherFrameworkOnTheirClasspath() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("io.agentscope.core.model.Model"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("org.springframework.ai.chat.model.ChatModel"));
        ChatModel alternateBackend = new ChatModel() {
            public String getModelName() {
                return "alternate";
            }

            public Flux<ChatResponse> stream(List<ChatMessage> messages, List<ToolSchema> tools, ChatOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder()
                                .text(messages.getLast().getTextContent())
                                .build()))
                        .usage(ChatUsage.builder()
                                .inputTokens(3)
                                .outputTokens(1)
                                .build())
                        .build());
            }
        };
        var reply = alternateBackend.stream(
                        List.of(ChatMessage.builder()
                                .role(MessageRole.USER)
                                .textContent("portable")
                                .build()),
                        List.of(),
                        null)
                .blockLast();
        assertEquals(4, reply.getUsage().getTotalTokens());
        assertEquals("portable", ((TextBlock) reply.getContent().getFirst()).getText());
    }

    @Test
    void requestOverridesAndExtensionDataAreIsolatedFromCallerMutations() {
        var nested = new ArrayList<Object>(List.of("initial"));
        var source = new LinkedHashMap<String, Object>();
        source.put("values", nested);
        var defaults = ChatOptions.builder()
                .temperature(.8)
                .additionalBodyParams(source)
                .executionConfig(ExecutionOptions.builder()
                        .timeout(java.time.Duration.ofSeconds(45))
                        .maxAttempts(3)
                        .build())
                .build();
        nested.add("changed");
        source.put("other", true);
        var request = ChatOptions.builder()
                .temperature(.2)
                .additionalBodyParam("mode", "json")
                .build();
        var merged = ChatOptions.mergeOptions(request, defaults);
        assertEquals(.2, merged.getTemperature());
        assertEquals(3, merged.getExecutionConfig().getMaxAttempts());
        assertEquals(List.of("initial"), merged.getAdditionalBodyParams().get("values"));
        assertFalse(merged.getAdditionalBodyParams().containsKey("other"));
        assertEquals("json", merged.getAdditionalBodyParams().get("mode"));
        assertThrows(UnsupportedOperationException.class, () -> merged.getAdditionalBodyParams()
                .put("x", 1));
        assertThrows(
                IllegalArgumentException.class, () -> new StructuredBlock("invalid", Map.of("native", new Object())));
    }

    @Test
    void businessContractsCannotImportAnOrchestrationSdk() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isDirectory(root.resolve("agentstart-engine"))) root = root.getParent();
        assertNotNull(root, "Repository root must be available for architecture verification");
        var paths = List.of(
                "agentstart-foundation/agentstart-ai-api/src/main/java",
                "agentstart-engine/agentstart-agent/src/main/java",
                "agentstart-engine/agentstart-workflow/src/main/java",
                "agentstart-context/agentstart-rag/src/main/java",
                "agentstart-context/agentstart-rag-tools/src/main/java",
                "agentstart-integrations/agentstart-plugin-agent/src/main/java");
        for (String directory : paths)
            try (var files = Files.walk(root.resolve(directory))) {
                for (Path source :
                        files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String code = Files.readString(source);
                    assertFalse(
                            code.contains("io.agentscope."),
                            source + " leaks the orchestration SDK into business code");
                    assertFalse(code.contains("org.springframework.ai."), source + " reintroduces Spring AI");
                }
            }
    }
}
