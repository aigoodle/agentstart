package io.aigoodle.web.controller;

import static io.aigoodle.common.context.UserContextHolder.currentTenantId;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.skill.archive.SkillArchive;
import io.aigoodle.skill.entity.SkillEntity;
import io.aigoodle.skill.service.SkillService;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@ConditionalOnBean(SkillService.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ServletSkillUploadController {
    private final SkillService service;

    public ServletSkillUploadController(SkillService service) {
        this.service = service;
    }

    @PostMapping(value = "/skills/upload", consumes = "multipart/form-data")
    public ApiResponse<SkillEntity> upload(
            @RequestParam(required = false) String id,
            @RequestParam(required = false) Long version,
            @RequestPart("file") MultipartFile file)
            throws IOException {
        if (file.getSize() > SkillArchive.MAX_UPLOAD)
            return ApiResponse.error("invalid_skill_package", "技能包不能超过 1 MiB");
        return ApiResponse.ok(
                service.upload(currentTenantId(), id, version, file.getOriginalFilename(), file.getBytes()));
    }
}
