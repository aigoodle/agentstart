package io.aigoodle.agent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.entity.AgentVersionEntity;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.entity.AppModelConfigEntity;
import io.aigoodle.agent.mapper.AgentVersionMapper;
import io.aigoodle.agent.mapper.AppMapper;
import io.aigoodle.agent.runtime.AgentRuntime;
import io.aigoodle.agent.runtime.AgentRuntimeExtension;
import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

class AgentInvocationServiceTest {
    private static final String FORM = "{\"variables\":[],\"invocation\":{\"version\":1}}";

    @Test
    void publicationAndRollbackValidateExactFormAndNeverLoadLaterEdits() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), "invocation-version"), AgentVersionEntity.class);
        var versions = mock(AgentVersionMapper.class);
        var apps = mock(AppMapper.class);
        var configs = mock(AppModelConfigService.class);
        var support = mock(AgentInvocationSupport.class);
        var service = new AgentVersionService(versions, apps, configs);
        var app = new AppEntity();
        app.setId("a");
        app.setTenantId("t");
        app.setMode("agent");
        var sidecar = new AppModelConfigEntity();
        sidecar.setUserInputFormJson(FORM);
        when(apps.selectOne(any())).thenReturn(app);
        when(configs.findByAppId("t", "a")).thenReturn(sidecar);
        assertThatThrownBy(() -> service.publish("t", "a", "admin", "v1")).isInstanceOf(PlatformException.class);
        verifyNoInteractions(versions);

        service.setInvocationSupport(support);
        var snapshot = service.publish("t", "a", "admin", "v1");
        snapshot.setId("v1");
        when(versions.selectOne(any())).thenReturn(snapshot);
        sidecar.setUserInputFormJson("[]");
        assertThat(new AgentDefinitionFactory(configs).create(app).getUserInputFormJson())
                .isNull();
        var published = service.definition("t", "a", null);
        assertThat(published.getUserInputFormJson()).isEqualTo(FORM);
        assertThat(published.getInvocationVersionId()).isEqualTo("v1");
        assertThat(JsonUtils.toJson(published)).doesNotContain("invocationVersionId");
        doThrow(new PlatformException("disabled")).when(support).validatePublication(any());
        assertThatThrownBy(() -> service.rollback("t", "a", "v1", "admin", null))
                .hasMessage("disabled");
        verify(support, times(2)).validatePublication(argThat(d -> FORM.equals(d.getUserInputFormJson())));
        verify(versions, times(1)).insert(any(AgentVersionEntity.class));
    }

    @Test
    void previewAndProductionUseSeparateDefinitionsAndPreparedRequests() {
        var drafts = mock(AgentService.class);
        var versions = mock(AgentVersionService.class);
        var runtime = mock(AgentRuntimeExtension.class);
        when(runtime.runtimeType()).thenReturn("AGENTSCOPE");
        var registry = new AgentRuntimeRegistry(mock(AgentRuntime.class), List.of(runtime));
        clearInvocations(runtime);
        var service = new AgentExecutionService(drafts, versions, registry);
        var support = mock(AgentInvocationSupport.class);
        service.setInvocationSupport(support);
        var app = new AppEntity();
        var published = AgentDefinition.builder()
                .userInputFormJson(FORM)
                .invocationVersionId("v1")
                .build();
        var draft = published.toBuilder().invocationVersionId(null).build();
        when(drafts.require("t", "a")).thenReturn(app);
        when(drafts.toDefinition(app)).thenReturn(draft);
        when(versions.definition("t", "a", null)).thenReturn(published);
        when(support.config(published, "entry")).thenReturn(Map.of("revision", "v1"));
        when(support.config(draft, "entry")).thenReturn(Map.of("revision", "draft"));
        assertThat(service.invocationConfig("t", "a", false, "entry")).containsEntry("revision", "v1");
        assertThat(service.invocationConfig("t", "a", true, "entry")).containsEntry("revision", "draft");
        var raw = AgentRequest.of("q");
        var normalized = raw.toBuilder().variables(Map.of("tone", "gentle")).build();
        var selected = AgentDefinition.builder().modelName("selected").build();
        when(support.bind(published, raw)).thenReturn(new AgentInvocationSupport.Bound(selected, normalized));
        var ready = service.prepare("t", "a", null, false, raw);
        assertThat(ready.request()).isSameAs(normalized);
        verifyNoInteractions(runtime);
        ready.run(null, null);
        verify(runtime).run(same(selected), same(normalized), isNull(), isNull());
        verify(support).bind(published, raw);
        when(support.bind(draft, raw)).thenThrow(new PlatformException("invalid"));
        assertThatThrownBy(() -> service.previewDraft("t", "a", raw, null, null))
                .hasMessage("invalid");
        verifyNoMoreInteractions(runtime);
    }

    @Test
    void refusesStaleConfiguredRequestAfterRollbackToLegacy() {
        var versions = mock(AgentVersionService.class);
        var runtime = mock(AgentRuntime.class);
        var service = new AgentExecutionService(
                mock(AgentService.class), versions, new AgentRuntimeRegistry(runtime, List.of()));
        when(versions.definition("t", "a", null)).thenReturn(new AgentDefinition());
        assertThat(service.invocationConfig("t", "a", false, null)).containsEntry("mode", "legacy");
        var stale = AgentRequest.builder()
                .variables(Map.of("configRevision", "old"))
                .build();
        assertThatThrownBy(() -> service.runPublished("t", "a", null, stale, null, null))
                .isInstanceOfSatisfying(
                        PlatformException.class, e -> assertThat(e.getCode()).isEqualTo("config_changed"));
        verifyNoInteractions(runtime);
    }
}
