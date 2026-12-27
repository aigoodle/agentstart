package io.aigoodle.web.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.aigoodle.web.common.GlobalExceptionHandler;
import io.aigoodle.web.common.ServletInputExceptionHandler;
import io.aigoodle.web.controller.WorkflowStreamController;
import io.aigoodle.workflow.service.WorkflowService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Both web stacks are on the test classpath. Only the host's adapters should be active. */
class WebStackAssemblyTest {
    private static final Class<?>[] WEB_COMPONENTS = {
        GoodleWebProperties.class,
        GlobalExceptionHandler.class,
        GoodleWebAutoConfiguration.ServletSupport.class,
        GoodleWebAutoConfiguration.ReactiveSupport.class,
        WorkflowStreamController.class
    };

    @Test
    void servletHostUsesMvcConfigurersAndEmitterController() {
        new WebApplicationContextRunner()
                .withBean(WorkflowService.class, () -> mock(WorkflowService.class))
                .withUserConfiguration(WEB_COMPONENTS)
                .run(context -> {
                    assertThat(context)
                            .hasNotFailed()
                            .hasSingleBean(ServletInputExceptionHandler.class)
                            .hasSingleBean(WorkflowStreamController.class)
                            .doesNotHaveBean(WebFluxConfigurer.class);
                    assertThat(context.getBeansOfType(WebMvcConfigurer.class))
                            .containsOnlyKeys("springAgentPathPrefixConfigurer", "springAgentCorsConfigurer");
                });
    }

    @Test
    void reactiveHostSkipsServletAdaptersEvenWhenMvcIsPresent() {
        new ReactiveWebApplicationContextRunner()
                .withBean(WorkflowService.class, () -> mock(WorkflowService.class))
                .withUserConfiguration(WEB_COMPONENTS)
                .run(context -> {
                    assertThat(context)
                            .hasNotFailed()
                            .doesNotHaveBean(ServletInputExceptionHandler.class)
                            .doesNotHaveBean(WorkflowStreamController.class)
                            .doesNotHaveBean(WebMvcConfigurer.class);
                    assertThat(context.getBeansOfType(WebFluxConfigurer.class))
                            .containsOnlyKeys(
                                    "springAgentReactivePathPrefixConfigurer", "springAgentReactiveCorsConfigurer");
                });
    }
}
