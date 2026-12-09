package io.aigoodle.web.controller;

import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.web.support.ArtifactContentResponse;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.core.io.buffer.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/artifacts")
@ConditionalOnBean(ArtifactService.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class ArtifactContentController {
    private final ArtifactService service;

    public ArtifactContentController(ArtifactService service) {
        this.service = service;
    }

    @GetMapping("/{id}/content")
    public ResponseEntity<Flux<DataBuffer>> content(
            @PathVariable String id,
            @RequestParam(required = false) String ticket,
            @RequestParam(defaultValue = "false") boolean download,
            @RequestHeader(value = "Range", required = false) String range) {
        var response = ArtifactContentResponse.prepare(service, id, ticket, download, range);
        Flux<DataBuffer> body = response.content() == null
                ? Flux.empty()
                : DataBufferUtils.readInputStream(
                                response.content()::get, DefaultDataBufferFactory.sharedInstance, 65536)
                        .subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
        return new ResponseEntity<>(body, response.headers(), response.status());
    }
}
