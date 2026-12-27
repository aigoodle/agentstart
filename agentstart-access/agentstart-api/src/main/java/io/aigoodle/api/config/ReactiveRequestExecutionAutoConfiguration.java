package io.aigoodle.api.config;

import io.aigoodle.common.context.UserContextHolder;
import io.micrometer.context.ContextRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ReactiveAdapterRegistry;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.web.reactive.config.BlockingExecutionConfigurer;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import reactor.core.publisher.Hooks;

/**
 * Registered by both HTTP modules so either can be used alone. Keep synchronous
 * controller work, including chat authorization and JDBC, off the event loop.
 */
@AutoConfiguration(
        beforeName = {
            "io.aigoodle.web.config.GoodleWebAutoConfiguration",
            "io.aigoodle.completion.config.GoodleCompletionAutoConfiguration"
        })
@ConditionalOnClass(WebFluxConfigurer.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class ReactiveRequestExecutionAutoConfiguration implements WebFluxConfigurer {
    /** 独立 Web 宿主没有安装平台观测模块时，仅传播身份上下文。 */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingBean(type = "io.aigoodle.telemetry.core.ReactiveObservationAutoConfiguration")
    static class StandaloneUserContext {
        StandaloneUserContext() {
            ContextRegistry.getInstance()
                    .registerThreadLocalAccessor(
                            UserContextHolder.CONTEXT_KEY,
                            UserContextHolder::get,
                            UserContextHolder::set,
                            UserContextHolder::clear);
            Hooks.enableAutomaticContextPropagation();
        }
    }

    @Override
    public void configureBlockingExecution(BlockingExecutionConfigurer configurer) {
        configurer.setExecutor(new VirtualThreadTaskExecutor("agentstart-http-"));
        configurer.setControllerMethodPredicate(
                method -> method.getBeanType().getPackageName().startsWith("io.aigoodle.")
                        && ReactiveAdapterRegistry.getSharedInstance()
                                        .getAdapter(method.getReturnType().getParameterType())
                                == null);
    }
}
