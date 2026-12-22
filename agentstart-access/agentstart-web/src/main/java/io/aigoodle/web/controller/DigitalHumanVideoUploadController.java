package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;
import static io.aigoodle.common.context.UserContextHolder.currentUserId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.artifact.VideoCaptionService;
import java.io.IOException;
import java.nio.file.Files;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@RestController
@RequestMapping("/digital-human/video")
@ConditionalOnBean(ArtifactService.class)
public class DigitalHumanVideoUploadController {
    private final ArtifactService artifacts;
    private final ObjectProvider<VideoCaptionService> captions;

    public DigitalHumanVideoUploadController(ArtifactService artifacts, ObjectProvider<VideoCaptionService> captions) {
        this.artifacts = artifacts;
        this.captions = captions;
    }

    @PostMapping("/{id}/captions")
    public Mono<ApiResponse<ArtifactFile>> caption(@PathVariable String id, @RequestBody VideoCaptionService.Request request) {
        var tenant = currentTenantId();
        var owner = currentUserId();
        var service = captions.getIfAvailable();
        if (service == null) return Mono.just(ApiResponse.error("captions_unavailable", "字幕服务未启用。"));
        return Mono.fromCallable(() -> ApiResponse.ok(service.caption(tenant, owner, id, request)))
                .subscribeOn(Schedulers.boundedElastic());
    }

    /** Keep raw bytes out of JSON, operation history and model context. */
    @PostMapping(consumes = {"video/mp4", "video/webm"})
    public ApiResponse<ArtifactFile> upload(
            @RequestParam String filename, @RequestHeader("Content-Type") String contentType, @RequestBody byte[] body)
            throws IOException {
        if (body.length < 12 || body.length > 25 * 1024 * 1024)
            throw new IllegalArgumentException("请上传 25 MB 以内的 MP4 或 WebM 视频");
        boolean webm = MediaType.parseMediaType(contentType).getSubtype().equalsIgnoreCase("webm");
        boolean matches = webm
                ? body[0] == 0x1a && body[1] == 0x45 && body[2] == (byte) 0xdf && body[3] == (byte) 0xa3
                : body[4] == 'f' && body[5] == 't' && body[6] == 'y' && body[7] == 'p';
        if (!matches) throw new IllegalArgumentException("文件内容与视频格式不符");
        String name = filename.replaceAll("[\\\\/:*?\"<>|\\p{Cc}]", "_").trim();
        if (name.isEmpty() || name.length() > 255) throw new IllegalArgumentException("请检查视频文件名");
        var tenant = currentTenantId();
        var owner = currentUserId();
        var file = Files.createTempFile("digital-human-upload-", webm ? ".webm" : ".mp4");
        try {
            Files.write(file, body);
            return ApiResponse.ok(artifacts.storeLocalFile(
                    tenant, owner, null, "digital-human-chat", name, name, webm ? "video/webm" : "video/mp4", file));
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
