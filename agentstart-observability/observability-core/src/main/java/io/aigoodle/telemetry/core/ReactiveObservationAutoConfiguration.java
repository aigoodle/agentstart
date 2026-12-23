package io.aigoodle.telemetry.core;

import io.aigoodle.common.context.ModelExecutionScope;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.telemetry.api.ObservationContext;
import io.micrometer.context.ContextRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import reactor.core.publisher.Hooks;

/**
 * 在响应式应用中统一传播调用者、计量归属和父链路。只有三个可选依赖齐备时才启用。
 * 避免分别在模型、Web 和 Agent 的装配过程中反复覆盖进程级上下文访问器。
 */
@AutoConfiguration(beforeName = "io.aigoodle.web.config.ReactiveRequestExecutionAutoConfiguration")
@ConditionalOnClass({ContextRegistry.class, Hooks.class, UserContextHolder.class})
public class ReactiveObservationAutoConfiguration {
    public ReactiveObservationAutoConfiguration() {
        var registry = ContextRegistry.getInstance();
        registry.registerThreadLocalAccessor(
                UserContextHolder.CONTEXT_KEY,
                UserContextHolder::get,
                UserContextHolder::set,
                UserContextHolder::clear);
        registry.registerThreadLocalAccessor(
                ModelExecutionScope.CONTEXT_KEY,
                ModelExecutionScope::current,
                ModelExecutionScope::setCurrent,
                () -> ModelExecutionScope.setCurrent(null));
        registry.registerThreadLocalAccessor(
                ObservationContext.CONTEXT_KEY,
                ObservationContext::current,
                ObservationContext::setCurrent,
                () -> ObservationContext.setCurrent(null));
        Hooks.enableAutomaticContextPropagation();
    }
}
