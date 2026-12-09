package io.aigoodle.tool.annotation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.aigoodle.tool.ToolDefinition;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class AnnotatedToolProviderTest {

    @Test
    void discoversSchemaAndInvokesAgentScopeToolMethod() {
        @SuppressWarnings("unchecked")
        ObjectProvider<io.aigoodle.tool.ToolRegistry> registry = mock(ObjectProvider.class);
        AnnotatedToolProvider provider = new AnnotatedToolProvider(registry);

        provider.postProcessAfterInitialization(new GreetingTools(), "greetingTools");

        assertThat(provider.getTools()).hasSize(1);
        ToolDefinition tool = provider.getTools().getFirst();
        assertThat(tool.name()).isEqualTo("greet_person");
        assertThat(tool.description()).isEqualTo("Greets one person");
        assertThat(tool.inputSchema()).contains("name", "Person name");
        assertThat(tool.execute(Map.of("name", "Ada"))).isEqualTo("Hello Ada");
    }

    @Test
    void invokesThroughTheSpringProxyAndKeepsStructuredParameterSchemas() {
        var intercepted = new java.util.concurrent.atomic.AtomicInteger();
        var proxy = new org.springframework.aop.framework.ProxyFactory(new StructuredTools());
        proxy.addAdvice((org.aopalliance.intercept.MethodInterceptor) invocation -> {
            intercepted.incrementAndGet();
            return invocation.proceed();
        });
        @SuppressWarnings("unchecked")
        ObjectProvider<io.aigoodle.tool.ToolRegistry> registry = mock(ObjectProvider.class);
        var provider = new AnnotatedToolProvider(registry);
        provider.postProcessAfterInitialization(proxy.getProxy(), "structured");
        var definition = provider.getTools().getFirst();
        assertThat(definition.inputSchema()).contains("object", "values", "array", "integer");
        assertThat(definition.execute(Map.of("input", Map.of("values", java.util.List.of(2, 3)))))
                .isEqualTo(5);
        assertThat(intercepted.get()).isEqualTo(1);
    }

    public interface StructuredApi {
        reactor.core.publisher.Mono<Integer> sum(Numbers input);
    }

    public record Numbers(java.util.List<Integer> values) {}

    public static class StructuredTools implements StructuredApi {
        @Tool(name = "structured_sum", description = "Sum values")
        public reactor.core.publisher.Mono<Integer> sum(@ToolParam(name = "input") Numbers input) {
            return reactor.core.publisher.Mono.just(
                    input.values().stream().mapToInt(Integer::intValue).sum());
        }
    }

    public static final class GreetingTools {
        @Tool(name = "greet_person", description = "Greets one person")
        public String greet(@ToolParam(name = "name", description = "Person name") String name) {
            return "Hello " + name;
        }
    }
}
