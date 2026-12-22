package io.aigoodle.web.controller;

import io.aigoodle.api.ApiResponse;
import io.aigoodle.organization.OrganizationFlowLaunch;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/organization/flows")
@ConditionalOnBean(OrganizationFlowLaunch.class)
public class OrganizationFlowController {
    private final OrganizationFlowLaunch launches;

    public OrganizationFlowController(OrganizationFlowLaunch launches) {
        this.launches = launches;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> candidates() {
        return ApiResponse.ok(launches.candidates());
    }

    @PostMapping("/{appId}/launch")
    public ApiResponse<Map<String, Object>> launch(@PathVariable String appId, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(launches.launch(appId, body));
    }
}
