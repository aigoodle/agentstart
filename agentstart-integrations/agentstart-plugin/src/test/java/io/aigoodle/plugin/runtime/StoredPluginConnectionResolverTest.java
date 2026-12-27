package io.aigoodle.plugin.runtime;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.connector.*;
import io.aigoodle.connector.connection.ConnectorConnectionService;
import io.aigoodle.connector.execution.*;
import io.aigoodle.connector.installation.ConnectorInstallationService;
import io.aigoodle.connector.registry.ConnectorRegistry;
import java.util.*;
import org.junit.jupiter.api.*;

class StoredPluginConnectionResolverTest {
    ConnectorInstallationService installations = mock(ConnectorInstallationService.class);
    ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    ConnectorRegistry registry = mock(ConnectorRegistry.class);
    StoredPluginConnectionResolver resolver = new StoredPluginConnectionResolver(installations, connections, registry);
    ConnectorDefinition definition = mock(ConnectorDefinition.class);

    ConnectorExecutionRequest request(String connection) {
        return new ConnectorExecutionRequest(
                new ConnectorKey("plugin", "media.image"),
                "generate",
                null,
                connection,
                Map.of("prompt", "cat"),
                new ConnectorExecutionContext("exec", "tenant-a", "user", null, null, "run", "node", Map.of()));
    }

    ConnectorConnectionService.ConnectionView connection(String id, String installation) {
        return new ConnectorConnectionService.ConnectionView(
                id, "tenant-a", installation, "default", "CONFIGURED", false);
    }

    @BeforeEach
    void setup() {
        when(installations.list("tenant-a"))
                .thenReturn(List.of(new ConnectorInstallationService.InstallationView(
                        "image-install", "tenant-a", "plugin", "media.image", "1", "NATIVE", true, "REVIEWED")));
        when(registry.get(any())).thenReturn(definition);
        when(definition.action("generate"))
                .thenReturn(new ConnectorActionDefinition(
                        "generate", null, null, null, null, false, null, null, Map.of("useDefaultConnection", true)));
    }

    @Test
    void resolvesOnlyTheCurrentTenantsMatchingInstallationConfiguration() {
        when(connections.list("tenant-a"))
                .thenReturn(List.of(connection("other", "other-install"), connection("default", "image-install")));
        var saved = new ConnectorConnectionService.ResolvedConnection(
                Map.of("defaultModel", Map.of("modelId", "seedream")), Map.of());
        when(connections.resolve("default", "tenant-a", "image-install")).thenReturn(saved);
        assertThat(resolver.resolve(request(null))).isSameAs(saved);
    }

    @Test
    void legacyWorkflowBlankInstallationAndConnectionIdsUseTenantInstallation() {
        var saved = new ConnectorConnectionService.ResolvedConnection(
                Map.of("defaultModel", Map.of("modelId", "seedream")), Map.of());
        when(connections.list("tenant-a")).thenReturn(List.of(connection("default", "image-install")));
        when(connections.resolve("default", "tenant-a", "image-install")).thenReturn(saved);
        for (String blank : List.of("", "   ")) {
            var base = request(blank);
            var legacy = new ConnectorExecutionRequest(
                    base.connector(), base.actionId(), blank, blank, base.arguments(), base.context());
            assertThat(resolver.resolve(legacy)).isSameAs(saved);
        }
        verify(connections, times(2)).resolve("default", "tenant-a", "image-install");
    }

    @Test
    void legacyInstallationIdCannotSelectAnotherTenantsConfiguration() {
        var base = request(null);
        var mismatch = new ConnectorExecutionRequest(
                base.connector(), base.actionId(), "different-tenant-install", null, base.arguments(), base.context());
        assertThat(resolver.resolve(mismatch).configuration()).isEmpty();
        verify(connections, never()).resolve(any(), any(), any());
    }

    @Test
    void pluginsWithoutTenantRecordsAreAvailable() {
        when(installations.list("tenant-a")).thenReturn(List.of());
        assertThat(resolver.resolve(request(null)).configuration()).isEmpty();
    }

    @Test
    void disabledLegacyRecordStillSuppliesTenantConfiguration() {
        when(installations.list("tenant-a"))
                .thenReturn(List.of(new ConnectorInstallationService.InstallationView(
                        "image-install", "tenant-a", "plugin", "media.image", "1", "NATIVE", false, "REVIEWED")));
        when(connections.list("tenant-a")).thenReturn(List.of(connection("default", "image-install")));
        var saved = new ConnectorConnectionService.ResolvedConnection(Map.of("prompt", "tenant default"), Map.of());
        when(connections.resolve("default", "tenant-a", "image-install")).thenReturn(saved);
        assertThat(resolver.resolve(request(null))).isSameAs(saved);
    }

    @Test
    void anotherTenantDoesNotInheritConfigurationOrLegacyBinding() {
        var otherContext =
                new ConnectorExecutionContext("exec", "tenant-b", "user", null, null, "run", "node", Map.of());
        var other = new ConnectorExecutionRequest(
                request(null).connector(), "generate", "image-install", null, Map.of(), otherContext);
        assertThat(resolver.resolve(other).configuration()).isEmpty();
        verify(installations).list("tenant-b");
        verify(connections, never()).resolve(any(), any(), any());
    }

    @Test
    void explicitConnectionWinsAndIsValidatedByConnectionService() {
        var saved = new ConnectorConnectionService.ResolvedConnection(Map.of(), Map.of());
        when(connections.list("tenant-a")).thenReturn(List.of(connection("chosen", "image-install")));
        when(connections.resolve("chosen", "tenant-a", "image-install")).thenReturn(saved);
        assertThat(resolver.resolve(request("chosen"))).isSameAs(saved);
    }

    @Test
    void foreignTenantOrDifferentPluginConnectionIsRejected() {
        when(connections.list("tenant-a")).thenReturn(List.of(connection("other-plugin", "other-install")));
        for (String id : List.of("foreign-tenant-connection", "other-plugin")) {
            assertThatThrownBy(() -> resolver.resolve(request(id)))
                    .isInstanceOf(ConnectorException.class)
                    .extracting(error -> ((ConnectorException) error).code())
                    .isEqualTo("plugin_connection_mismatch");
        }
        verify(connections, never()).resolve(any(), any(), any());
    }

    @Test
    void noDefaultAllowsNodeOnlyModelSelection() {
        assertThat(resolver.resolve(request(null)).configuration()).isEmpty();
    }

    @Test
    void selectedDefaultAppliesOnlyWhenNoExplicitConnectionWasSpecified() {
        var primary = new ConnectorConnectionService.ConnectionView(
                "chosen", "tenant-a", "image-install", "primary", "CONFIGURED", false, true);
        var other = connection("other", "image-install");
        when(connections.list("tenant-a")).thenReturn(List.of(other, primary));
        var saved = new ConnectorConnectionService.ResolvedConnection(Map.of("name", "chosen"), Map.of());
        var override = new ConnectorConnectionService.ResolvedConnection(Map.of("name", "other"), Map.of());
        when(connections.resolve("chosen", "tenant-a", "image-install")).thenReturn(saved);
        when(connections.resolve("other", "tenant-a", "image-install")).thenReturn(override);
        assertThat(resolver.resolve(request(null))).isSameAs(saved);
        assertThat(resolver.resolve(request("other"))).isSameAs(override);
    }

    @Test
    void multipleDefaultsRequireExplicitSelection() {
        when(connections.list("tenant-a"))
                .thenReturn(List.of(connection("a", "image-install"), connection("b", "image-install")));
        assertThatThrownBy(() -> resolver.resolve(request(null))).isInstanceOf(ConnectorException.class);
        verify(connections, never()).resolve(any(), any(), any());
    }

    @Test
    void actionsWithoutOptInKeepExistingEmptyDefaultBehavior() {
        when(definition.action("generate"))
                .thenReturn(
                        new ConnectorActionDefinition("generate", null, null, null, null, false, null, null, Map.of()));
        assertThat(resolver.resolve(request(null)).configuration()).isEmpty();
        verifyNoInteractions(connections);
    }
}
