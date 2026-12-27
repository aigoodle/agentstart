package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.artifact.ArtifactFile;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.web.support.AudioUpload;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 上传时即按当前租户及用户归档，流程配置仅保存成果 ID。 */
@RestController
@ConditionalOnBean(ArtifactService.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class AudioUploadController {
    private final AudioUpload uploads;

    public AudioUploadController(AudioUpload uploads) {
        this.uploads = uploads;
    }

    @PostMapping(value = "/audio-files", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Mono<ApiResponse<ArtifactFile>> upload(@RequestBody Flux<DataBuffer> body) {
        var caller = UserContextHolder.get();
        return Mono.deferContextual(context -> {
            var principal = UserContextHolder.getReactive(context).orElse(caller);
            uploads.requireUser(principal);
            return DataBufferUtils.join(body, uploads.limit())
                    .switchIfEmpty(Mono.error(new IllegalArgumentException("音频为空")))
                    .onErrorMap(DataBufferLimitException.class, e -> uploads.tooLarge())
                    .map(AudioUploadController::bytes)
                    .flatMap(data -> Mono.fromCallable(
                                    () -> UserContextHolder.callAs(principal, () -> uploads.save(data)))
                            .subscribeOn(Schedulers.boundedElastic()));
        });
    }

    private static byte[] bytes(DataBuffer buffer) {
        try {
            byte[] data = new byte[buffer.readableByteCount()];
            buffer.read(data);
            return data;
        } finally {
            DataBufferUtils.release(buffer);
        }
    }
}
