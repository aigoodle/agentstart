package io.aigoodle.runtime.agentscope;

import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.aigoodle.agent.config.AgentProperties;
import io.aigoodle.agent.runtime.IsolatedAgentRuntimeFactory;
import io.aigoodle.model.runtime.ModelInstanceResolver;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.tool.execution.CurrentUserToolExecutionContextProvider;
import io.aigoodle.tool.execution.ToolExecutionContextProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        afterName = {
            "io.aigoodle.model.config.GoodleModelAutoConfiguration",
            "io.aigoodle.tool.config.GoodleToolsAutoConfiguration",
            "io.aigoodle.skill.config.GoodleSkillAutoConfiguration"
        },
        before = AgentScopeAutoConfiguration.class)
@ConditionalOnBean({ModelInstanceResolver.class, ToolRegistry.class})
public class AgentScopeFactoryAutoConfiguration {
    /** 隔离评测与生产执行共享模型解析规则，分别管理工具、记忆和状态。 */
    @Bean
    @ConditionalOnMissingBean
    public IsolatedAgentRuntimeFactory isolatedAgentRuntimeFactory(
            ModelInstanceResolver models, ObjectProvider<AgentProperties> properties) {
        return new IsolatedAgentScopeRuntime(
                models, properties.getIfAvailable(AgentProperties::new).getDefaultRuntime());
    }

    @Bean
    @ConditionalOnMissingBean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "spring-agent.agentscope",
            name = {"harness.enabled", "memory.enabled"},
            havingValue = "true",
            matchIfMissing = true)
    public io.aigoodle.memory.WorkspaceMemoryReader agentScopeMemoryReader(
            @org.springframework.beans.factory.annotation.Value(
                            "${spring-agent.agentscope.workspace:data/agentscope/workspaces}")
                    String workspace) {
        return new AgentScopeMemoryReader(java.nio.file.Path.of(workspace));
    }

    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(
            io.aigoodle.agent.strategy.AgentFunctionCallingExecutor.class)
    public io.aigoodle.agent.strategy.AgentFunctionCallingExecutor agentScopeFunctionCallingExecutor() {
        return new io.aigoodle.runtime.agentscope.strategy.FunctionCallingChatExchange();
    }

    @Bean
    public io.aigoodle.memory.MemoryForgetListener agentScopeMemoryForgetListener(
            ObjectProvider<AgentScopeAgentFactory> factories) {
        return new io.aigoodle.memory.MemoryForgetListener() {
            public void conversationForgotten(String tenant, String owner, String conversation) {
                clear(tenant, owner, conversation);
            }

            public void personForgotten(String tenant, String owner) {
                clear(tenant, owner, null);
            }

            private void clear(String tenant, String owner, String conversation) {
                factories.stream()
                        .filter(DefaultAgentScopeAgentFactory.class::isInstance)
                        .map(DefaultAgentScopeAgentFactory.class::cast)
                        .forEach(factory -> factory.forgetPersonalState(tenant, owner, conversation));
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(AgentScopeAgentFactory.class)
    public AgentScopeAgentFactory agentScopeAgentFactory(
            ModelInstanceResolver models,
            ToolRegistry tools,
            ObjectProvider<ToolExecutionContextProvider> identities,
            ObjectProvider<SkillResolver> skills,
            ObjectProvider<AgentStateStore> stores,
            org.springframework.core.env.Environment environment,
            ObjectProvider<io.aigoodle.agent.service.AgentToolCatalog> catalogs,
            ObjectProvider<io.aigoodle.agent.api.AgentClient> executions,
            ObjectProvider<io.aigoodle.memory.MemoryManager> memories,
            ObjectProvider<AgentScopeModels> nativeModels,
            ObjectProvider<io.aigoodle.observability.api.LlmMeasurementSink> metrics,
            ObjectProvider<io.aigoodle.telemetry.api.ObservationTracer> tracers) {
        String backend = environment.getProperty("spring-agent.agentscope.state-store", "memory");
        if (!java.util.Set.of("memory", "jdbc").contains(backend)) {
            throw new IllegalArgumentException("Unsupported AgentScope state store: " + backend);
        }
        AgentStateStore stateStore = stores.getIfAvailable();
        if (stateStore == null && "jdbc".equals(backend)) {
            throw new IllegalStateException(
                    "AgentScope JDBC state store requires a JdbcTemplate or a host AgentStateStore");
        }
        if (stateStore == null) stateStore = new InMemoryAgentStateStore();
        var factory = new DefaultAgentScopeAgentFactory(
                models,
                tools,
                skills.getIfAvailable(SkillResolver::none),
                stateStore,
                definition -> catalogs.getObject()
                        .resolve(
                                definition,
                                (id, request) -> PublishedAgentDelegation.run(
                                        definition, id, request, (target, delegatedRequest) -> executions
                                                .getObject()
                                                .runDelegated(definition.getTenantId(), target, delegatedRequest))),
                memories.getIfAvailable(),
                identities.getIfAvailable(CurrentUserToolExecutionContextProvider::new));
        boolean harness = environment.getProperty("spring-agent.agentscope.harness.enabled", Boolean.class, true);
        factory.configure(
                nativeModels.getIfAvailable(),
                metrics.getIfAvailable(),
                tracers.getIfAvailable(),
                harness
                        ? java.nio.file.Path.of(environment.getProperty(
                                "spring-agent.agentscope.workspace", "data/agentscope/workspaces"))
                        : null,
                environment.getProperty("spring-agent.agentscope.memory.enabled", Boolean.class, true),
                environment.getProperty("spring-agent.agentscope.compaction.trigger-tokens", Integer.class, 24000));
        return factory;
    }
}
