package io.aigoodle.web.controller;

import io.aigoodle.agent.service.AppService;
import io.aigoodle.api.ApiResponse;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.telemetry.api.*;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/apps/{appId}/observability")
@ConditionalOnBean({ObservationQueryService.class, AppService.class})
public class RunObservabilityController {
    private org.springframework.beans.factory.ObjectProvider<ObservationDeliveryStatus> delivery;

    @org.springframework.beans.factory.annotation.Autowired
    public void setDelivery(org.springframework.beans.factory.ObjectProvider<ObservationDeliveryStatus> delivery) {
        this.delivery = delivery;
    }

    private final ObservationQueryService queries;
    private List<CompletedRunExporter> exporters = List.of();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setExporters(List<CompletedRunExporter> exporters) {
        this.exporters = List.copyOf(exporters);
    }

    private final AppService apps;

    public RunObservabilityController(ObservationQueryService queries, AppService apps) {
        this.queries = queries;
        this.apps = apps;
    }

    @GetMapping("/delivery")
    public ApiResponse<Map<String, Object>> delivery(@PathVariable String appId) {
        String tenant = authorize(appId);
        var status = delivery == null ? null : delivery.getIfAvailable();
        Map<String, Object> result = new LinkedHashMap<>(status == null ? Map.of("mode", "embedded") : status.health());
        result.put("querySource", queries.source(tenant));
        result.put(
                "exporters",
                exporters.stream().flatMap(e -> e.delivery(tenant).stream()).toList());
        return ApiResponse.ok(result);
    }

    @GetMapping("/traces")
    public ApiResponse<RunPage> list(
            @PathVariable String appId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String conversationId,
            @RequestParam(defaultValue = "25") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        String tenant = authorize(appId);
        return ApiResponse.ok(
                queries.query(new RunQuery(tenant, appId, null, conversationId, status, true, limit, offset)));
    }

    @GetMapping("/traces/{traceId}")
    public ApiResponse<List<RunData>> trace(@PathVariable String appId, @PathVariable UUID traceId) {
        String tenant = authorize(appId);
        List<RunData> runs = queries.trace(tenant, traceId);
        if (runs.isEmpty()
                || runs.stream().anyMatch(run -> !appId.equals(run.metadata().get("app_id"))))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ApiResponse.ok(runs);
    }

    @GetMapping("/runs/{runId}")
    public ApiResponse<RunData> run(@PathVariable String appId, @PathVariable UUID runId) {
        String tenant = authorize(appId);
        return ApiResponse.ok(queries.find(tenant, runId)
                .filter(run -> appId.equals(run.metadata().get("app_id")))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }

    private String authorize(String appId) {
        String tenant = UserContextHolder.currentTenantId();
        apps.require(tenant, appId);
        return tenant;
    }
}
