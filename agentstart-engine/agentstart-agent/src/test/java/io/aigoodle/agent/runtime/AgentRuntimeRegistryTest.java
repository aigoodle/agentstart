package io.aigoodle.agent.runtime;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.agent.api.AgentStep;
import io.aigoodle.common.exception.PlatformException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class AgentRuntimeRegistryTest {
    @Test
    void selectsExplicitExtensionAndNeverSilentlyFallsBackForUnknownRuntime() {
        AgentRuntime nativeRuntime = mock(AgentRuntime.class);
        AgentRuntimeExtension custom = extension("CUSTOM_RUNTIME", "custom");
        AgentRuntimeRegistry registry = new AgentRuntimeRegistry(nativeRuntime, List.of(custom));
        AgentDefinition definition = AgentDefinition.builder()
                .id("agent-1")
                .runtimeType("custom-runtime")
                .runtimeRef("support-agent")
                .build();

        assertThat(registry.run(definition, AgentRequest.of("hello"), null, null)
                        .getText())
                .isEqualTo("custom");
        verifyNoInteractions(nativeRuntime);

        definition.setRuntimeType("missing-runtime");
        assertThatThrownBy(() -> registry.run(definition, AgentRequest.of("hello"), null, null))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("not installed");
        verifyNoInteractions(nativeRuntime);
    }

    @Test
    void agentManagementDoesNotPullAnSdkOntoTheClasspath() {
        assertThatThrownBy(() -> Class.forName("io.agentscope.core.model.Model"))
                .isInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void hostDefaultOnlyAffectsUnpinnedRequests() {
        var legacy = mock(AgentRuntime.class);
        var registry = new AgentRuntimeRegistry(
                legacy,
                List.of(extension("CUSTOM_RUNTIME", "custom"), extension("AGENTSCOPE", "pinned")),
                List.of(),
                "custom-runtime");
        var request = AgentRequest.of("hello");
        var definition = AgentDefinition.builder().id("app").build();
        assertThat(registry.run(definition, request).getText()).isEqualTo("custom");
        assertThat(registry.capabilities("NATIVE").synchronousExport()).isFalse();
        definition.setRuntimeType("AGENTSCOPE");
        assertThat(registry.run(definition, request).getText()).isEqualTo("pinned");
        assertThatThrownBy(() -> new AgentRuntimeRegistry(legacy, List.of(), List.of(), "NATIVE"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(legacy);
    }

    @Test
    void missingSdkCannotStartANewRunThroughLegacyAliases() {
        AgentRuntime legacy = mock(AgentRuntime.class);
        AgentRuntimeRegistry registry = new AgentRuntimeRegistry(legacy, List.of());
        assertThat(registry.runtimeTypes()).isEmpty();
        for (String type : new String[] {null, "", " NATIVE ", "agentscope"}) {
            assertThat(registry.available(type)).isFalse();
            var definition = AgentDefinition.builder().runtimeType(type).build();
            assertThatThrownBy(() -> registry.run(definition, AgentRequest.of("hello")))
                    .isInstanceOf(PlatformException.class)
                    .hasMessageContaining("AGENTSCOPE");
        }
        verifyNoInteractions(legacy);
    }

    @Test
    void appliesHostInterceptorsInStableOrderToEveryRuntime() {
        AgentRuntime nativeRuntime = mock(AgentRuntime.class);
        AgentRuntimeExtension custom = extension("CUSTOM_RUNTIME", "custom");
        ArrayList<String> calls = new ArrayList<>();
        AgentRuntimeInterceptor later = interceptor(20, "later", calls);
        AgentRuntimeInterceptor earlier = interceptor(-10, "earlier", calls);
        AgentRuntimeRegistry registry =
                new AgentRuntimeRegistry(nativeRuntime, List.of(custom), List.of(later, earlier));

        AgentResponse response = registry.run(
                AgentDefinition.builder().runtimeType("CUSTOM_RUNTIME").build(), AgentRequest.of("hello"), null, null);

        assertThat(response.getText()).isEqualTo("custom");
        assertThat(calls).containsExactly("earlier:before", "later:before", "later:after", "earlier:after");
        verifyNoInteractions(nativeRuntime);
    }

    @Test
    void interceptorCanFailClosedBeforeTheSelectedRuntimeExecutes() {
        AgentRuntime nativeRuntime = mock(AgentRuntime.class);
        AgentRuntimeInterceptor policy = new AgentRuntimeInterceptor() {
            @Override
            public AgentResponse intercept(AgentRuntimeInvocation invocation, Chain chain) {
                throw new PlatformException("quota_exceeded", "Tenant quota exceeded", null);
            }
        };
        AgentRuntimeRegistry registry = new AgentRuntimeRegistry(nativeRuntime, List.of(), List.of(policy));

        assertThatThrownBy(() -> registry.run(AgentDefinition.builder().build(), AgentRequest.of("hello")))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("quota");
        verifyNoInteractions(nativeRuntime);
    }

    @Test
    void tenantScopedRunOperationsFailBeforeDelegatingToForeignRuntime() {
        AgentRuntime nativeRuntime = mock(AgentRuntime.class);
        AgentRunSnapshot foreign = new AgentRunSnapshot(
                "run-1",
                "tenant-b",
                "agent-1",
                "conversation-1",
                AgentRunStatus.RUNNING,
                "{}",
                "{}",
                null,
                null,
                1,
                null,
                null,
                null,
                null);
        when(nativeRuntime.findRun("run-1")).thenReturn(Optional.of(foreign));
        AgentRuntimeRegistry registry = new AgentRuntimeRegistry(nativeRuntime, List.of());

        assertThat(registry.findRun("tenant-a", "run-1")).isEmpty();
        assertThatThrownBy(() -> registry.runEventsForTenant("tenant-a", "run-1", 0, 20))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("not found");
        assertThatThrownBy(() -> registry.cancelForTenant("tenant-a", "run-1"))
                .isInstanceOf(PlatformException.class)
                .hasMessageContaining("not found");

        verify(nativeRuntime, never()).runEvents(anyString(), anyLong(), anyInt());
        verify(nativeRuntime, never()).cancel(anyString());
    }

    @Test
    void tenantAuthorizationAndRoutingUseTheSameSnapshot() {
        var store = new InMemoryAgentRunStore();
        var definition = AgentDefinition.builder().id("a").runtimeType("CUSTOM").build();
        var snapshot = store.create("pinned", definition, AgentRequest.of("test"), "conversation");
        var legacy = mock(AgentRuntime.class);
        var custom = mock(AgentRuntimeExtension.class);
        when(custom.runtimeType()).thenReturn("CUSTOM");
        when(legacy.findRun("pinned")).thenReturn(Optional.of(snapshot));
        when(custom.cancel("pinned")).thenReturn(snapshot);
        var command = new AgentResumeCommand("approval", AgentResumeCommand.Decision.APPROVE);
        when(custom.resume("pinned", command))
                .thenReturn(AgentResponse.forConversation("conversation").complete("ok"));
        var registry = new AgentRuntimeRegistry(legacy, List.of(custom));
        registry.runEventsForTenant(snapshot.tenantId(), "pinned", 0, 5);
        verify(legacy).findRun("pinned");
        verify(custom).runEvents("pinned", 0, 5);
        assertThat(registry.resumeForTenant(snapshot.tenantId(), "pinned", command)
                        .getText())
                .isEqualTo("ok");
        verify(legacy, times(2)).findRun("pinned");
        assertThat(registry.cancelForTenant(snapshot.tenantId(), "pinned")).isSameAs(snapshot);
        verify(legacy, times(3)).findRun("pinned");
    }

    @Test
    void historicalNativeSnapshotsKeepTheirOriginalRecoveryBackend() {
        var store = new InMemoryAgentRunStore();
        var definition =
                AgentDefinition.builder().id("legacy").runtimeType("NATIVE").build();
        store.create("old-run", definition, AgentRequest.of("hello"), "old-conversation");
        store.transition("default", "old-run", AgentRunStatus.RUNNING, null, null);
        AgentRuntime retired = mock(AgentRuntime.class);
        when(retired.findRun("old-run")).thenReturn(store.find("default", "old-run"));
        when(retired.cancel("old-run"))
                .thenReturn(store.find("default", "old-run").orElseThrow());
        var sdk = extension("AGENTSCOPE", "new SDK run");
        var registry = new AgentRuntimeRegistry(retired, List.of(sdk));
        assertThat(registry.cancel("old-run").runId()).isEqualTo("old-run");
        verify(retired).cancel("old-run");
        assertThat(registry.run(definition, AgentRequest.of("new request")).getText())
                .isEqualTo("new SDK run");
        verify(retired, never()).run(any(), any(), any(), any());
    }

    private static AgentRuntimeExtension extension(String type, String answer) {
        return new AgentRuntimeExtension() {
            @Override
            public String runtimeType() {
                return type;
            }

            @Override
            public AgentResponse run(
                    AgentDefinition definition,
                    AgentRequest request,
                    Consumer<AgentStep> steps,
                    Consumer<String> tokens) {
                return AgentResponse.forConversation(request.getConversationId())
                        .complete(answer);
            }
        };
    }

    private static AgentRuntimeInterceptor interceptor(int order, String name, List<String> calls) {
        return new AgentRuntimeInterceptor() {
            @Override
            public int order() {
                return order;
            }

            @Override
            public AgentResponse intercept(AgentRuntimeInvocation invocation, Chain chain) {
                calls.add(name + ":before");
                try {
                    return chain.proceed(invocation);
                } finally {
                    calls.add(name + ":after");
                }
            }
        };
    }
}
