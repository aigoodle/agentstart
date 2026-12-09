package io.aigoodle.tool;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ToolResultPresentationTest {
    @Test
    void buildsHtmlComponentsFromCompletedFilesWithoutMutatingPluginData() {
        String id = "a".repeat(64);
        var raw = Map.of(
                "imageUrl",
                "http://localhost:5178/agent-start/artifacts/" + id + "/content",
                "files",
                List.of(
                        Map.of("artifactId", id, "kind", "image", "status", "READY"),
                        Map.of("url", "https://example.com/pending.png", "kind", "image", "status", "PENDING"),
                        Map.of("url", "javascript:alert(1)", "kind", "image")));
        var config = new ToolResultPresentation("IMAGE_PREVIEW", "先展示图片，再简短说明尺寸");
        var result = (Map<?, ?>) config.present(raw);
        assertSame(raw, result.get("data"));
        var presentation = (Map<?, ?>) result.get("presentation");
        assertEquals(
                List.of("<agent-image src=\"/agent-start/artifacts/" + id + "/content\" alt=\"生成的图片\"></agent-image>"),
                presentation.get("html"));
        assertEquals("agent-image", presentation.get("component"));
        assertEquals(1, presentation.get("version"));
        assertFalse(presentation.containsKey("markdown"));
        assertTrue(presentation.get("instructions").toString().contains("先展示图片"));
        assertFalse(raw.containsKey("presentation"));
    }

    @Test
    void failedOrPendingResultsDoNotInventPreviewsAndUnsupportedModesFailEarly() {
        var config = new ToolResultPresentation("IMAGE_PREVIEW", null);
        var result =
                (Map<?, ?>) config.present(Map.of("status", "PENDING", "imageUrl", "https://example.com/image.png"));
        assertEquals(List.of(), ((Map<?, ?>) result.get("presentation")).get("html"));
        assertThrows(IllegalArgumentException.class, () -> new ToolResultPresentation("RAW_HTML", ""));
    }

    @Test
    void escapesHtmlAttributesWithoutChangingTheUnderlyingUrl() {
        var raw = Map.of("imageUrl", "https://example.com/image.png?width=512&height=512");
        var result = (Map<?, ?>) new ToolResultPresentation("IMAGE_PREVIEW", "").present(raw);
        assertEquals(
                List.of("<agent-image src=\"https://example.com/image.png?width=512&amp;height=512"
                        + "\" alt=\"生成的图片\"></agent-image>"),
                ((Map<?, ?>) result.get("presentation")).get("html"));
        assertSame(raw, result.get("data"));
    }

    @Test
    void resultConfigurationIsScopedAndNeverBecomesAnInvocationArgument() {
        var arguments = new java.util.concurrent.atomic.AtomicReference<Map<String, Object>>();
        ToolDefinition tool = new ToolDefinition() {
            public String name() {
                return "image";
            }

            public String description() {
                return "Generate";
            }

            public String inputSchema() {
                return "{}";
            }

            public Object execute(Map<String, Object> value) {
                arguments.set(value);
                return Map.of("ok", true);
            }
        };
        var global = new ToolRegistry(List.of(tool), List.of());
        var scoped = global.withResultPresentations(Map.of("image", new ToolResultPresentation("DEFAULT", "简洁回答")))
                .withArgumentPresets(Map.of("image", Map.of("size", "2K")))
                .scoped(List.of(tool));
        var raw = scoped.execute("image", Map.of("prompt", "cat"));
        assertEquals(Map.of("prompt", "cat", "size", "2K"), arguments.get());
        assertEquals("", global.resultGuidance("image"));
        assertEquals("简洁回答", scoped.resultGuidance("image"));
        assertTrue(((Map<?, ?>) scoped.presentResult("image", raw)).containsKey("presentation"));
        assertSame(raw, global.presentResult("image", raw));
    }
}
