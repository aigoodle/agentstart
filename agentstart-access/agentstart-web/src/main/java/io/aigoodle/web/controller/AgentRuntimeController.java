package io.aigoodle.web.controller;

import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.api.ApiResponse;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only capability discovery for embedded Agent editors. */
@RestController
@ConditionalOnBean(AgentRuntimeRegistry.class)
@RequestMapping("/agent-runtimes")
public class AgentRuntimeController {
    public record View(
            String type,
            boolean nativeRuntime,
            List<String> strategies,
            boolean approvals,
            boolean structuredOutput,
            boolean memory) {
        static View from(String type, AgentRuntimeRegistry registry) {
            var capabilities = registry.capabilities(type);
            return new View(
                    type,
                    AgentRuntimeRegistry.NATIVE.equals(type),
                    capabilities.strategies().stream().map(Enum::name).toList(),
                    capabilities.approvals(),
                    capabilities.structuredOutput(),
                    capabilities.memory());
        }
    }

    private final AgentRuntimeRegistry runtimes;

    public AgentRuntimeController(AgentRuntimeRegistry runtimes) {
        this.runtimes = runtimes;
    }

    @GetMapping
    public ApiResponse<List<View>> list() {
        return ApiResponse.ok(runtimes.runtimeTypes().stream()
                .map(type -> View.from(type, runtimes))
                .toList());
    }
}
