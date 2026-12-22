package io.aigoodle.common.util;

import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ArtifactMessagesTest {
    @Test
    void deduplicatesLegacyPayloadAndKeepsModelMemoryFreeOfObjectUrls() {
        String id = "a".repeat(64), url = "https://files.example/artifacts/app/2026-12-10/image.png";
        var file = Map.of(
                "artifactId",
                id,
                "kind",
                "image",
                "status",
                "READY",
                "url",
                url,
                "previewUrl",
                url,
                "downloadUrl",
                url,
                "byteSize",
                10);
        var old = Map.of(
                "success",
                true,
                "data",
                Map.of(
                        "images",
                        List.of(file),
                        "files",
                        List.of(file, file),
                        "imageUrl",
                        url,
                        "usage",
                        Map.of("image_count", 1)));
        var compact = ArtifactMessages.compact(old);
        assertThat(compact).containsOnlyKeys("text", "files");
        assertThat((List<?>) compact.get("files")).hasSize(1);
        assertThat((Map<?, ?>) ((List<?>) compact.get("files")).getFirst()).hasSize(3);
        String json = ArtifactMessages.chatText(JsonUtils.toJson(old));
        assertThat(json).contains(url).doesNotContain("previewUrl", "imageUrl", "usage");
        assertThat(ArtifactMessages.modelText(json))
                .contains(id, "已生成 1 张图片。")
                .doesNotContain("https://", ".png", "previewUrl");
        assertThat(ArtifactMessages.chatText(json)).isEqualTo(json);
    }

    @Test
    void preservesNormalTextAndRejectsUnstoredOrSignedFiles() {
        assertThat(ArtifactMessages.modelText("请修改上一张图片")).isEqualTo("请修改上一张图片");
        assertThat(ArtifactMessages.compact(Map.of(
                        "files",
                        List.of(Map.of(
                                "artifactId",
                                "b".repeat(64),
                                "kind",
                                "image",
                                "status",
                                "PENDING",
                                "url",
                                "https://files.example/a.png")))))
                .isNull();
        assertThat(ArtifactMessages.compact(Map.of(
                        "files",
                        List.of(Map.of(
                                "artifactId",
                                "b".repeat(64),
                                "kind",
                                "image",
                                "url",
                                "https://files.example/a.png?sign=expired")))))
                .isNull();
    }
}
