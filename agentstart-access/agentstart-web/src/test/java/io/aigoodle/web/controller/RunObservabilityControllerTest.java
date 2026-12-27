package io.aigoodle.web.controller;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.service.AppService;
import io.aigoodle.telemetry.api.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class RunObservabilityControllerTest {
    @Test
    void authorizationRunsBeforeAnyQuery() {
        var apps = mock(AppService.class);
        var queries = mock(ObservationQueryService.class);
        var controller = new RunObservabilityController(queries, apps);
        var exporter = mock(CompletedRunExporter.class);
        controller.setExporters(List.of(exporter));
        when(apps.require("default", "hidden")).thenThrow(new SecurityException("denied"));
        assertThatThrownBy(() -> controller.list("hidden", null, null, 10, 0)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> controller.trace("hidden", UUID.randomUUID())).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> controller.delivery("hidden")).isInstanceOf(SecurityException.class);
        verifyNoInteractions(queries, exporter);
    }

    @Test
    void tenantAndAppAreBoundToEveryListQuery() {
        var apps = mock(AppService.class);
        var queries = mock(ObservationQueryService.class);
        var controller = new RunObservabilityController(queries, apps);
        controller.list("app", "error", "conversation", 20, 40);
        verify(apps).require("default", "app");
        verify(queries).query(new RunQuery("default", "app", null, "conversation", "error", true, 20, 40));
    }
}
