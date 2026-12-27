package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.skill.archive.SkillArchive;
import io.aigoodle.skill.entity.SkillEntity;
import io.aigoodle.skill.service.SkillService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@ConditionalOnBean(SkillService.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class ReactiveSkillUploadController {
    private final SkillService service;

    public ReactiveSkillUploadController(SkillService service) {
        this.service = service;
    }

    @PostMapping(value = "/skills/upload", consumes = "multipart/form-data")
    public Mono<ApiResponse<SkillEntity>> upload(
            @RequestParam(required = false) String id,
            @RequestParam(required = false) Long version,
            @RequestPart("file") FilePart file) {
        return DataBufferUtils.join(file.content(), SkillArchive.MAX_UPLOAD)
                .map(buffer -> {
                    try {
                        byte[] bytes = new byte[buffer.readableByteCount()];
                        buffer.read(bytes);
                        return bytes;
                    } finally {
                        DataBufferUtils.release(buffer);
                    }
                })
                .defaultIfEmpty(new byte[0])
                .flatMap(bytes -> SkillController.blocking(
                        () -> ApiResponse.ok(service.upload(currentTenantId(), id, version, file.filename(), bytes))))
                .onErrorReturn(
                        org.springframework.core.io.buffer.DataBufferLimitException.class,
                        ApiResponse.error("invalid_skill_package", "技能包不能超过 1 MiB"));
    }
}
