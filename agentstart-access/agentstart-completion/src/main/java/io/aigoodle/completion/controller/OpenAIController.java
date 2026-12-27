package io.aigoodle.completion.controller;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.completion.dto.openai.OpenAIChatRequest;
import io.aigoodle.completion.dto.openai.OpenAIErrorResponse;
import io.aigoodle.completion.dto.openai.OpenAIModelList;
import io.aigoodle.completion.service.AppGenerateService;
import io.aigoodle.completion.support.AppAccessResolver;
import io.aigoodle.completion.support.ChatAccessContext;
import io.aigoodle.completion.support.ChatAccessPolicy;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Keep the public OpenAI wire contract separate from the console and Dify protocols. */
@RestController
@RequestMapping("${spring-agent.web.base-path:/agent-start}")
@ConditionalOnBean({
    AppGenerateService.class,
    io.aigoodle.agent.api.AgentClient.class,
    io.aigoodle.agent.service.AppService.class
})
public class OpenAIController {
    private final AppGenerateService generations;
    private final AppAccessResolver resolver;
    private final ChatAccessPolicy policy;

    public OpenAIController(AppGenerateService generations, AppAccessResolver resolver, ChatAccessPolicy policy) {
        this.generations = generations;
        this.resolver = resolver;
        this.policy = policy;
    }

    @GetMapping(value = "/v1/models", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<OpenAIModelList>> models(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return Mono.fromCallable(() -> resolver.withTokenApp(authorization, policy, access -> ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .body(new OpenAIModelList("list", List.of(generations.externalModel(access))))))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping(
            value = {"/v1/chat/completions", "/chat/completions/{appId}"},
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.TEXT_EVENT_STREAM_VALUE})
    public Mono<ResponseEntity<?>> openAICompletions(
            @PathVariable(required = false) String appId,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody OpenAIChatRequest request) {
        return Mono.<ResponseEntity<?>>fromCallable(() -> resolver.withTokenApp(authorization, policy, access -> {
                    if (appId != null && !appId.equals(access.appId())) {
                        throw new PlatformException(
                                "api_key_app_mismatch", "API key does not match the target application", null);
                    }
                    return complete(access, request);
                }))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private ResponseEntity<?> complete(ChatAccessContext access, OpenAIChatRequest request) {
        OpenAIInputs.prepare(request, generations.externalModel(access).id(), access.appId());
        if (request.streaming()) {
            var events = generations.generateStream(access.appId(), access.tenantId(), access.userId(), request);
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_EVENT_STREAM)
                    .body(OpenAIStream.adapt(request, events));
        }
        var result = generations.generateBlocking(access.appId(), access.tenantId(), access.userId(), request);
        OpenAIError.checkFinish(result);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(result);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<OpenAIErrorResponse> error(Exception exception) {
        var error = OpenAIError.from(exception);
        var response = ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_JSON);
        if (error.status() == HttpStatus.UNAUTHORIZED) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return response.body(error.body());
    }
}
