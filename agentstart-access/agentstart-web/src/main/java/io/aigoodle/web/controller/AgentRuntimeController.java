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
        static View from(String type) {
            boolean sdk = "AGENTSCOPE".equals(type);
            boolean builtIn = AgentRuntimeRegistry.NATIVE.equals(type);
            return new View(
                    type,
                    builtIn,
                    sdk || builtIn
                            ? java.util.Arrays.stream(io.aigoodle.agent.api.AgentStrategyType.values())
                                    .map(Enum::name)
                                    .toList()
                            : List.of(),
                    sdk || builtIn,
                    sdk,
                    sdk || builtIn);
        }
    }

    private final AgentRuntimeRegistry runtimes;

    public AgentRuntimeController(AgentRuntimeRegistry runtimes) {
        this.runtimes = runtimes;
    }

    @GetMapping
    public ApiResponse<List<View>> list() {
        return ApiResponse.ok(runtimes.runtimeTypes().stream().map(View::from).toList());
    }
}
