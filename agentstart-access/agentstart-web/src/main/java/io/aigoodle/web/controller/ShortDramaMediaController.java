package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;
import static io.aigoodle.common.context.UserContextHolder.currentUserId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HexFormat;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** Archive raw local media into the authenticated artifact library without logging Base64 in workflow inputs. */
@RestController
@RequestMapping("/short-drama")
@ConditionalOnBean(ArtifactService.class)
public class ShortDramaMediaController {
    private final ArtifactService artifacts;

    public ShortDramaMediaController(ArtifactService artifacts) {
        this.artifacts = artifacts;
    }

    @PostMapping(
            value = "/media",
            consumes = {"image/jpeg", "image/png", "image/webp", "video/mp4", "video/webm"})
    public ApiResponse<ArtifactFile> upload(
            @RequestParam String filename, @RequestHeader("Content-Type") MediaType type, @RequestBody byte[] body)
            throws IOException {
        String name = filename.replaceAll("[\\\\/:*?\"<>|\\p{Cc}]", "_").strip();
        if (name.isEmpty() || name.length() > 180) throw new IllegalArgumentException("请检查文件名。");
        String mime = type.getType() + "/" + type.getSubtype();
        int limit = (mime.startsWith("video/") ? 25 : 5) * 1024 * 1024;
        if (body.length < 12 || body.length > limit) throw new IllegalArgumentException("图片不能超过 5 MB，视频不能超过 25 MB。");
        String magic = HexFormat.of().formatHex(body, 0, 12);
        boolean matches =
                switch (mime) {
                    case "image/jpeg" -> magic.startsWith("ffd8ff");
                    case "image/png" -> magic.startsWith("89504e470d0a1a0a");
                    case "image/webp" -> magic.startsWith("52494646") && magic.endsWith("57454250");
                    case "video/mp4" -> magic.startsWith("66747970", 8);
                    case "video/webm" -> magic.startsWith("1a45dfa3");
                    default -> false;
                };
        if (!matches) throw new IllegalArgumentException("素材与文件类型不符。");
        var file = Files.createTempFile("drama-shot-", ".bin");
        try {
            Files.write(file, body);
            return ApiResponse.ok(artifacts.storeLocalFile(
                    currentTenantId(), currentUserId(), null, "short-drama", name, name, mime, file));
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
