package io.aigoodle.plugin.runtime;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.plugin.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;

class PluginWorkflowCatalogTest {
    private static final String PLUGIN =
            """
            id: demo.media
            version: '1'
            configurationSchema: {type: object}
            requestedCapabilities: [private.read]
            actions:
              - id: generate
                timeout: PT2M
                inputSchema:
                  type: object
                  properties:
                    mode: {type: string, enum: [clip, still]}
                    password: {type: string, writeOnly: true}
                metadata:
                  privateKey: hidden
                  executionMode: ASYNC
                  workflowNode: {title: 旧入口, icon: image, taskTimeoutSeconds: 90}
                  uiSchema: {order: [mode]}
              - id: inspect
              - id: private-action
            """;

    private PluginManifest load(String declarations) throws Exception {
        return PluginManifests.load(new ByteArrayResource((PLUGIN + declarations).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void exposesOnlyRegisteredActionsAndPreservesOrderAndUi() throws Exception {
        var plugin = load(
                """
                workflowNodes:
                  - {id: tools, title: 媒体处理, actionIds: [inspect, generate]}
                  - {id: clip, title: 视频, actionIds: [generate], defaults: {mode: clip}}
                """);
        var entries = new PluginWorkflowCatalog(List.of(plugin), List.of()).list("first");
        assertThat(entries).extracting(PluginWorkflowCatalog.Entry::id).containsExactly("clip", "tools");
        assertThat(entries.getFirst().defaults()).containsEntry("mode", "clip");
        assertThat(entries.getLast().actions())
                .extracting(PluginWorkflowCatalog.Action::id)
                .containsExactly("inspect", "generate");
        var action = entries.getFirst().actions().getFirst();
        assertThat(action.timeout()).isEqualTo("PT2M");
        assertThat(action.metadata()).containsKeys("uiSchema", "executionMode", "taskTimeoutSeconds");
        assertThat(JsonUtils.toJson(entries))
                .doesNotContain("private-action", "privateKey", "configurationSchema", "requestedCapabilities", "旧入口");
    }

    @Test
    void tenantExtensionsAreReadAfreshAndCannotOverwriteLegacyEntries() throws Exception {
        var plugin = load("");
        var extra = new PluginWorkflowNode("inspect", "检查", null, null, List.of("inspect"), null);
        var catalog = new PluginWorkflowCatalog(
                List.of(plugin),
                List.of(tenant -> tenant.equals("first") ? Map.of(plugin.id(), List.of(extra)) : Map.of()));
        assertThat(catalog.list("first")).hasSize(2);
        assertThat(catalog.list("second")).singleElement().satisfies(entry -> {
            assertThat(entry.title()).isEqualTo("旧入口");
            assertThat(entry.id()).isEqualTo("generate");
        });
        var collision = new PluginWorkflowCatalog(
                List.of(plugin), List.of(tenant -> Map.of(plugin.id(), plugin.workflowNodes())));
        assertThatThrownBy(() -> collision.list("first")).hasMessageContaining("重复");
    }

    @Test
    void rejectsUnknownActionsDuplicateIdsAndInvalidPresets() {
        for (var declarations : List.of(
                "[{id: a, title: A, actionIds: [missing]}]",
                "[{id: a, title: A, actionIds: [inspect, inspect]}]",
                "[{id: a, title: A, actionIds: [inspect]}, {id: a, title: B, actionIds: [generate]}]",
                "[{id: a, title: A, actionIds: [inspect, generate], defaults: {mode: clip}}]")) {
            assertThatThrownBy(() -> load("workflowNodes: " + declarations)).isInstanceOf(RuntimeException.class);
        }
        for (var preset : List.of("mode: invalid", "password: no", "bad: field", "mode: '{{#start.mode#}}'")) {
            var declaration = "workflowNodes: [{id: a, title: A, actionIds: [generate], defaults: {" + preset + "}}]";
            assertThatThrownBy(() -> new PluginWorkflowCatalog(List.of(load(declaration)), List.of()))
                    .isInstanceOf(RuntimeException.class);
        }
    }
}
