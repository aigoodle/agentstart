package io.aigoodle.server.config;

import io.aigoodle.completion.dto.openai.OpenAIChatResponse;
import io.aigoodle.completion.dto.openai.OpenAIErrorResponse;
import io.aigoodle.completion.dto.openai.OpenAIModelList;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The assembled server can describe both the stream and JSON variants of ResponseEntity<?>. */
@Configuration(proxyBeanMethods = false)
class ChatApiDocumentation {
    private static final String BEARER = "applicationKey";

    @Bean
    OpenApiCustomizer chatApi(@Value("${spring-agent.web.base-path:/agent-start}") String prefix) {
        var base = prefix.replaceAll("/+$", "") + "/v1/";
        return api -> {
            var paths = api.getPaths();
            if (paths == null || paths.get(base + "chat/completions") == null) return;
            var components = api.getComponents();
            components.addSecuritySchemes(
                    BEARER,
                    new SecurityScheme()
                            .type(SecurityScheme.Type.HTTP)
                            .scheme("bearer")
                            .description("Published application API key"));
            for (Class<?> dto : List.of(OpenAIChatResponse.class, OpenAIModelList.class, OpenAIErrorResponse.class))
                ModelConverters.getInstance(true).readAll(dto).forEach(components::addSchemas);
            var chat = paths.get(base + "chat/completions").getPost();
            protect(chat);
            if (chat.getParameters() != null)
                chat.setParameters(chat.getParameters().stream()
                        .filter(p -> !"appId".equals(p.getName()))
                        .toList());
            chat.setSummary("Chat with the application bound to this key");
            chat.setDescription(
                    "Select the application ID returned by GET /v1/models. The final message must be user text. "
                            + "History and generation settings require an agent or one unambiguous compatible workflow node. "
                            + "Tools, media and structured response formats are unsupported. A started stream may emit an error before [DONE].");
            var responses = chat.getResponses();
            responses.addApiResponse(
                    "200",
                    new ApiResponse()
                            .description("Chat result or data-only SSE ending with [DONE]")
                            .content(
                                    json("OpenAIChatResponse")
                                            .addMediaType(
                                                    "text/event-stream",
                                                    new MediaType()
                                                            .schema(new StringSchema())
                                                            .example(
                                                                    "data: {\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Hi\"}}]}\n\ndata: [DONE]\n\n"))));
            Schema<?> shared = components.getSchemas().get("OpenAIChatRequest");
            if (shared != null && shared.getProperties() != null) {
                var request = new ObjectSchema();
                shared.getProperties().forEach((key, schema) -> {
                    if (!List.of("app_id", "debug", "workflow_id", "human_input", "invoke_from")
                            .contains(key)) request.addProperty(key, schema);
                });
                request.required(List.of("messages"));
                var text = new ObjectSchema()
                        .addProperty("type", new StringSchema()._enum(List.of("text")))
                        .addProperty("text", new StringSchema())
                        .required(List.of("type", "text"));
                var message = new ObjectSchema()
                        .addProperty(
                                "role", new StringSchema()._enum(List.of("system", "developer", "user", "assistant")))
                        .addProperty(
                                "content",
                                new ComposedSchema()
                                        .addOneOfItem(new StringSchema())
                                        .addOneOfItem(new ArraySchema().items(text)))
                        .required(List.of("role", "content"));
                request.addProperty("messages", new ArraySchema().minItems(1).items(message));
                request.addProperty(
                        "stop",
                        new ComposedSchema()
                                .addOneOfItem(new StringSchema().minLength(1))
                                .addOneOfItem(new ArraySchema()
                                        .minItems(1)
                                        .maxItems(4)
                                        .items(new StringSchema().minLength(1))));
                request.addProperty(
                        "response_format",
                        new ObjectSchema()
                                .addProperty("type", new StringSchema()._enum(List.of("text")))
                                .required(List.of("type")));
                request.addProperty("temperature", range(0, 2));
                request.addProperty("top_p", range(0, 1));
                request.addProperty("presence_penalty", range(-2, 2));
                request.addProperty("frequency_penalty", range(-2, 2));
                for (String limit : List.of("max_tokens", "max_completion_tokens"))
                    request.addProperty(
                            limit,
                            new IntegerSchema()
                                    .minimum(java.math.BigDecimal.ONE)
                                    .description("Set only one token limit. Prefer max_completion_tokens."));
                components.addSchemas("PublicChatRequest", request);
                chat.getRequestBody().setContent(json("PublicChatRequest"));
            }
            if (paths.get(base + "models") != null) {
                var models = paths.get(base + "models").getGet();
                protect(models);
                models.getResponses()
                        .addApiResponse(
                                "200",
                                new ApiResponse()
                                        .description("Authorized application")
                                        .content(json("OpenAIModelList")));
            }
            if (paths.get(base + "invocation-config") != null)
                bearer(paths.get(base + "invocation-config").getGet());
        };
    }

    private static Schema<?> range(int min, int max) {
        return new NumberSchema().minimum(java.math.BigDecimal.valueOf(min)).maximum(java.math.BigDecimal.valueOf(max));
    }

    private static Content json(String type) {
        return new Content()
                .addMediaType(
                        "application/json",
                        new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + type)));
    }

    private static void bearer(Operation operation) {
        operation.setSecurity(List.of(new SecurityRequirement().addList(BEARER)));
        if (operation.getParameters() != null)
            operation.setParameters(operation.getParameters().stream()
                    .filter(p -> !"Authorization".equalsIgnoreCase(p.getName()))
                    .toList());
    }

    private static void protect(Operation operation) {
        bearer(operation);
        for (String status : List.of("400", "401", "403", "404", "409", "429", "500", "502", "503")) {
            operation
                    .getResponses()
                    .addApiResponse(
                            status,
                            new ApiResponse().description("OpenAI error").content(json("OpenAIErrorResponse")));
        }
    }
}
