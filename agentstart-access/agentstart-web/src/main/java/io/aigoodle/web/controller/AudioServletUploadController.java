package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.web.support.AudioUpload;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnBean(ArtifactService.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class AudioServletUploadController {
    private final AudioUpload uploads;

    public AudioServletUploadController(AudioUpload uploads) {
        this.uploads = uploads;
    }

    @PostMapping(value = "/audio-files", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ApiResponse<ArtifactFile> upload(InputStream stream) throws IOException {
        uploads.requireUser(UserContextHolder.get());
        return uploads.save(stream.readNBytes(uploads.limit() + 1));
    }
}
