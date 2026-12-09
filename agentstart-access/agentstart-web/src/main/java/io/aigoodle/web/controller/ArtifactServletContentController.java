package io.aigoodle.web.controller;

import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.web.support.ArtifactContentResponse;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/artifacts")
@ConditionalOnBean(ArtifactService.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ArtifactServletContentController {
    private final ArtifactService service;

    public ArtifactServletContentController(ArtifactService service) {
        this.service = service;
    }

    @GetMapping("/{id}/content")
    public ResponseEntity<StreamingResponseBody> content(
            @PathVariable String id,
            @RequestParam(required = false) String ticket,
            @RequestParam(defaultValue = "false") boolean download,
            @RequestHeader(value = "Range", required = false) String range) {
        var response = ArtifactContentResponse.prepare(service, id, ticket, download, range);
        StreamingResponseBody body = response.content() == null
                ? null
                : output -> {
                    try (var input = response.content().get()) {
                        input.transferTo(output);
                    }
                };
        return new ResponseEntity<>(body, response.headers(), response.status());
    }
}
