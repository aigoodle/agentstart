package io.aigoodle.completion.controller;

import io.aigoodle.agent.service.AppService;
import io.aigoodle.api.ApiResponse;
import io.aigoodle.completion.support.ChatAccessPolicy;
import io.aigoodle.model.video.VideoModelService;
import io.aigoodle.model.video.VideoModelService.Choice;
import io.aigoodle.workflow.graph.NodeType;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnBean({AppService.class, WorkflowService.class, VideoModelService.class})
@RequestMapping("${spring-agent.web.base-path:/agent-start}/internal/apps/by-code/{appCode}")
public class DigitalHumanModelController {
    private final ChatAccessPolicy policy;
    private final AppService apps;
    private final WorkflowService workflows;
    private final VideoModelService videos;

    public DigitalHumanModelController(ChatAccessPolicy policy, AppService apps, WorkflowService workflows,
            VideoModelService videos) {
        this.policy = policy;
        this.apps = apps;
        this.workflows = workflows;
        this.videos = videos;
    }

    public record Route(String entry, boolean smart, boolean switchable, String defaultId, Set<String> voices) {}
    public record Catalog(List<Choice> models, List<Route> routes) {}

    @GetMapping("/digital-human-models")
    public ApiResponse<Catalog> models(@PathVariable String appCode) {
        var access = policy.authorizeInternalByCode(appCode);
        String tenant = access.tenantId();
        var app = apps.requireForChat(tenant, access.appId());
        var graph = workflows.publishedGraphForChat(tenant, app);
        var routes = new ArrayList<Route>();
        var choices = videos.digitalHumanModels(tenant);
        var catalogs = new HashMap<String, Set<String>>();
        for (var node : graph.getNodes()) {
            if (node.getType() != NodeType.CONNECTOR || !"plugin".equals(node.getString("provider"))
                    || !"media.video".equals(node.getString("connectorId")) || !"generate".equals(node.getString("actionId"))
                    || !(node.get("inputs") instanceof Map<?, ?> inputs)
                    || !(inputs.get("parameters") instanceof Map<?, ?> params)) continue;
            boolean smart = params.get("nativeSpeech") instanceof Map;
            if (!smart && !(params.get("narration") instanceof Map)) continue;
            String entry = node.getString("digitalHumanEntry",
                    String.valueOf(params.get("img_url")).contains("start.portraitId") ? "editor" : "chat");
            boolean switchable = "{{#start.videoModelId#}}".equals(params.get("videoModelId"));
            String defaultId = "";
            if (inputs.get("model") instanceof Map<?, ?> model) {
                for (var choice : choices) {
                    if (choice.id().equals(model.get("modelId")) || (Objects.toString(model.get("modelId"), "").isBlank()
                            && choice.name().equals(model.get("modelName"))
                            && choice.provider().equals(model.get("providerName")))) {
                        defaultId = choice.id();
                        break;
                    }
                }
            }
            Set<String> voices = Set.of();
            if (!smart && params.get("narration") instanceof Map<?, ?> speech && speech.get("modelId") instanceof String id)
                voices = catalogs.computeIfAbsent(id, key -> {
                    try {
                        return videos.narrator(tenant, key).voices();
                    } catch (IllegalArgumentException | UnsupportedOperationException | io.aigoodle.common.exception.PlatformException unavailable) {
                        return Set.of();
                    }
                });
            routes.add(new Route(entry, smart, switchable, defaultId, voices));
        }
        return ApiResponse.ok(new Catalog(choices.stream().filter(choice -> routes.stream().anyMatch(route ->
                route.switchable() || route.defaultId().equals(choice.id()))).toList(), routes));
    }
}
