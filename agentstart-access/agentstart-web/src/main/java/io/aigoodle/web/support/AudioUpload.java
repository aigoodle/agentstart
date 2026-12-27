package io.aigoodle.web.support;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.AudioFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;

/** WebFlux 与 Servlet 共用的音频上传限制和归档逻辑。 */
@Component
@ConditionalOnBean(ArtifactService.class)
public class AudioUpload {
    private final ArtifactService artifacts;
    private final int limit;

    public AudioUpload(
            ArtifactService artifacts, @Value("${spring-agent.web.max-upload-size:50MB}") DataSize maxUploadSize) {
        this.artifacts = artifacts;
        this.limit = (int) Math.min(maxUploadSize.toBytes(), AudioFormat.MAX_BYTES);
    }

    public int limit() {
        return limit;
    }

    public void requireUser(CurrentUser principal) {
        if (principal == null
                || principal.getUserId() == null
                || principal.getUserId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        }
    }

    public ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "音频超过上传大小限制");
    }

    public ApiResponse<ArtifactFile> save(byte[] data) {
        if (data.length > limit) throw tooLarge();
        var format = AudioFormat.detect(data);
        return ApiResponse.ok(artifacts.storeBytes(
                UserContextHolder.currentTenantId(),
                UserContextHolder.currentUserId(),
                null,
                "audio.upload",
                "上传音频",
                "audio." + format.extension(),
                format.mime(),
                data,
                new ArtifactService.LocalOrigin(UserContextHolder.currentAppId(), null, null, null)));
    }
}
