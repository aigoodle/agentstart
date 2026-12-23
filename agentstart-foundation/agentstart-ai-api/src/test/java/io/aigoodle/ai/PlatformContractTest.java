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
        var client = io.aigoodle.model.runtime.ModelClient.create(alternateBackend);
        assertEquals("业务调用", client.prompt().user("业务调用").call().content());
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
        var modules = new ArrayList<Path>();
        collectModules(root, modules);
        assertTrue(modules.stream().anyMatch(path -> path.endsWith("agentstart-agent")));
        assertTrue(modules.stream().anyMatch(path -> path.endsWith("agentstart-model-spi")));
        for (var module : modules) {
            String name = module.getFileName().toString();
            try (var files = Files.walk(module.resolve("src/main/java"))) {
                for (Path source :
                        files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    checkBoundary(name, source, Files.readString(source));
                }
            }
        }
    }

    /** 只遍历 Maven 子项目，新增供应商、插件和业务模块自动纳入检查，忽略编译产物。 */
    private static void collectModules(Path parent, List<Path> modules) throws java.io.IOException {
        try (var children = Files.newDirectoryStream(parent)) {
            for (Path child : children) {
                if (Files.isSymbolicLink(child) || !Files.isRegularFile(child.resolve("pom.xml"))) continue;
                if (Files.isDirectory(child.resolve("src/main/java"))) modules.add(child);
                collectModules(child, modules);
            }
        }
    }

    private static final Set<String> SDK_ADAPTERS = Set.of(
            "agentstart-model-agentscope",
            "agentstart-runtime-agentscope",
            "agentstart-vector-agentscope",
            "agentstart-store-elasticsearch",
            "agentstart-store-milvus",
            "agentstart-store-pgvector");

    private static void checkBoundary(String module, Path source, String code) {
        assertFalse(code.contains("org.springframework.ai."), source + " 重新引入了 Spring AI");
        if ("agentstart-runtime-agentscope".equals(module)) {
            for (String implementation : List.of(
                    "io.aigoodle.model.service.",
                    "io.aigoodle.model.entity.",
                    "io.aigoodle.observability.service.",
                    "io.aigoodle.observability.mapper.")) {
                assertFalse(code.contains(implementation), source + " 直接引用管理服务或持久化实现 " + implementation);
            }
        }
        if (SDK_ADAPTERS.contains(module)) return;
        // 服务端日志过滤器按日志类别匹配 SDK 客户端名称，不依赖客户端类型。
        if ("agentstart-server".equals(module) && source.endsWith("VisionRequestLogFilter.java")) {
            code = code.replace("\"io.agentscope.extensions.model.openai.OpenAIClient\"", "");
        }
        for (String dependency : List.of(
                "io.agentscope.",
                "io.aigoodle.model.adapter.agentscope.",
                "io.aigoodle.runtime.agentscope.",
                "io.aigoodle.tool.adapter.AgentScope",
                "io.aigoodle.knowledge.index.agentscope.")) {
            assertFalse(code.contains(dependency), source + " 直接依赖 SDK 或具体适配器 " + dependency);
        }
    }
}
