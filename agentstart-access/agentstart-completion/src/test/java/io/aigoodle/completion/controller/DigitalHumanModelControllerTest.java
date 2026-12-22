package io.aigoodle.completion.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.service.AppService;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.completion.support.*;
import io.aigoodle.model.video.*;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.service.WorkflowService;
import java.util.*;
import org.junit.jupiter.api.Test;

class DigitalHumanModelControllerTest {
    private final ChatAccessPolicy policy = mock(ChatAccessPolicy.class);
    private final AppService apps = mock(AppService.class);
    private final WorkflowService workflows = mock(WorkflowService.class);
    private final VideoModelService videos = mock(VideoModelService.class);
    private final DigitalHumanModelController controller =
            new DigitalHumanModelController(policy, apps, workflows, videos);

    @Test
    void onlyAuthorizedApplicationsCanRequestCapabilities() {
        when(policy.authorizeInternalByCode("private")).thenThrow(new SecurityException());
        assertThrows(SecurityException.class, () -> controller.models("private"));
        verifyNoInteractions(apps, workflows, videos);
    }

    @Test
    void exposesOnlyEnabledModelsAllowedByThePublishedGraphWithoutItsSecrets() {
        var app = new AppEntity();
        when(policy.authorizeInternalByCode("human")).thenReturn(
                new ChatAccessContext("app", "caller", "user", ChatAccessMode.INTERNAL));
        when(apps.requireForChat("caller", "app")).thenReturn(app);
        var params = new HashMap<String, Object>();
        params.put("nativeSpeech", Map.of("text", "secret-script"));
        var node = NodeDef.of("talk", NodeType.CONNECTOR).with("provider", "plugin")
                .with("connectorId", "media.video").with("actionId", "generate").with("digitalHumanEntry", "editor")
                .with("inputs", Map.of("model", Map.of("modelId", "first"), "parameters", params, "prompt", "private"));
        when(workflows.publishedGraphForChat("caller", app)).thenReturn(new WorkflowGraph().addNode(node));
        var limits = new DigitalHumanCapabilities(true, false, 4, 12);
        var first = new VideoModelService.Choice("first", "a", "provider", limits);
        var second = new VideoModelService.Choice("other", "b", "provider", limits);
        when(videos.digitalHumanModels("caller")).thenReturn(List.of(first, second));
        assertEquals(List.of(first), controller.models("human").getData().models());
        params.put("videoModelId", "{{#start.videoModelId#}}");
        var result = controller.models("human").getData();
        assertEquals(List.of(first, second), result.models());
        assertEquals("first", result.routes().getFirst().defaultId());
        assertTrue(result.routes().getFirst().smart());
        assertTrue(result.routes().getFirst().switchable());
        assertFalse(JsonUtils.toJson(result).contains("secret-script"));
        assertFalse(JsonUtils.toJson(result).contains("private"));
    }
}
