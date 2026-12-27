package io.aigoodle.plugin.codex;

import static org.assertj.core.api.Assertions.*;

import io.aigoodle.connector.execution.ConnectorExecutionContext;
import io.aigoodle.plugin.codex.CodexJobs.*;
import io.aigoodle.plugin.codex.CodexProperties.*;
import io.aigoodle.plugin.runtime.PluginWorkflowCatalog;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class CodexPolicyTest {
    private final Device worker = new Device("t", "worker", CodexAccess.hash("device-key"));
    private final Client client = new Client("api", "t", "owner", Set.of("worker"), CodexAccess.hash("client-key"));
    private final WorkflowGrant grant = new WorkflowGrant("t", "owner", "app", Set.of("worker"));

    private CodexAccess access(Client app) {
        return new CodexAccess(new CodexProperties(true, 2048, 60, List.of(app), List.of(worker), List.of(grant)));
    }

    @Test
    void notRegisteredUntilEnabled() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CodexAutoConfiguration.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(CodexJobs.class)
                        .doesNotHaveBean(CodexPlugin.class)
                        .doesNotHaveBean(CodexAccess.class));
    }

    @Test
    void invalidOrOverlappingGrantsFailClosed() {
        assertThatThrownBy(() -> access(new Client("api", "t", "owner", Set.of("worker"), worker.tokenSha256())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access(new Client("api", "other", "owner", Set.of("worker"), client.tokenSha256())))
                .isInstanceOf(IllegalArgumentException.class);
        var auth = access(client);
        assertThatThrownBy(() -> auth.worker("Bearer client-key")).isInstanceOf(Problem.class);
        assertThatThrownBy(() -> auth.caller("Bearer device-key")).isInstanceOf(Problem.class);
        assertThatThrownBy(() -> auth.caller("client-key")).isInstanceOf(Problem.class);
        assertThat(auth.caller("Bearer client-key").owner()).isEqualTo("owner");
        assertThat(auth.worker("Bearer device-key")).isEqualTo(new Worker("t", "worker"));
    }

    private ConnectorExecutionContext identity(String appId, String user, String execution) {
        return new ConnectorExecutionContext(execution, "t", user, null, null, "run", "node", Map.of("appId", appId));
    }

    @Test
    void workflowGrantsAreBoundToAppUserAndInvocation() {
        var auth = access(client);
        var allowed = auth.workflow(identity("app", "owner", "exec"));
        assertThat(allowed.targets()).containsExactly("worker");
        assertThat(allowed.clientId())
                .isNotEqualTo(auth.workflow(identity("app", "owner", "exec2")).clientId());
        assertThatThrownBy(() -> auth.workflow(identity("other", "owner", "exec")))
                .isInstanceOf(Problem.class);
        assertThatThrownBy(() -> auth.workflow(identity("app", "other", "exec")))
                .isInstanceOf(Problem.class);
    }

    @Test
    void workflowCatalogExposesAsyncAction() throws Exception {
        var plugin = new CodexPlugin(null, access(client), null);
        var manifest = plugin.manifest();
        var catalog = new PluginWorkflowCatalog(List.of(manifest), List.of());
        assertThat(catalog.list("t")).singleElement().satisfies(n -> assertThat(n.pluginId())
                .isEqualTo("codex"));
        assertThat(manifest.workflowNodes()).singleElement().satisfies(node -> assertThat(node.actionIds())
                .containsExactly("run"));
        assertThat(manifest.actions()).singleElement().satisfies(action -> {
            assertThat(action.idempotent()).isTrue();
            assertThat(action.metadata()).containsEntry("executionMode", "ASYNC");
        });
    }

    @Test
    void rejectUnexpectedNamesContentAndOversizeBeforeStorage() {
        var files = new ArtifactCodexFiles(null, null, 256);
        for (String name : List.of("../bad.md", "C:\\temp.txt", ".env", "x.sh", "a.txt ", "a\n.md", "a/b.pdf", "md"))
            assertThatThrownBy(() -> files.checkSlot(name)).as(name).isInstanceOf(Problem.class);
        files.checkSlot("用户报告.xlsx");
        for (String name :
                List.of("report.pdf", "report.json", "image.jpg", "image.png", "table.xlsx", "doc.docx", "a.pptx"))
            assertThatThrownBy(() -> files.stage(null, "j", "a", null, name, "hash", "invalid".getBytes()))
                    .as(name)
                    .isInstanceOfSatisfying(
                            Problem.class, e -> assertThat(e.code).isEqualTo("file_type"));
        assertThatThrownBy(() -> files.stage(null, "j", "a", null, "text.txt", "hash", new byte[257]))
                .isInstanceOfSatisfying(Problem.class, e -> assertThat(e.status).isEqualTo(413));
    }
}
