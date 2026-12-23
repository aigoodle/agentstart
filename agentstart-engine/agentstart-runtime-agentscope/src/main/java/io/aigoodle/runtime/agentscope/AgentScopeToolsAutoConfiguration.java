package io.aigoodle.runtime.agentscope;

import io.aigoodle.tool.ToolDefinition;
import io.aigoodle.tool.adapter.AgentScopeToolAdapter;
import io.aigoodle.tool.config.GoodleToolsAutoConfiguration;
import io.aigoodle.tool.execution.ToolExecutionContextProvider;
import io.aigoodle.tool.execution.ToolExecutionGateway;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.ConstructorArgumentValues;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** 只在安装 AgentScope 运行时后发布原生工具，统一复用平台权限网关和可信上下文。 */
@AutoConfiguration(after = GoodleToolsAutoConfiguration.class)
public class AgentScopeToolsAutoConfiguration {

    /** 注册时仅引用 Bean 名称，避免提前创建业务工具和依赖它们的服务。 */
    @Bean
    public static AgentScopeToolAdapterRegistrar agentAgentToolRegistrar() {
        return new AgentScopeToolAdapterRegistrar();
    }

    static class AgentScopeToolAdapterRegistrar implements BeanDefinitionRegistryPostProcessor {

        @Override
        public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
            // resolution needs a bean factory; handled in postProcessBeanFactory
        }

        @Override
        public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
            if (!(beanFactory instanceof BeanDefinitionRegistry registry)) {
                return;
            }
            if (beanFactory.getBeanNamesForType(ToolExecutionGateway.class, true, false).length == 0
                    || beanFactory.getBeanNamesForType(ToolExecutionContextProvider.class, true, false).length == 0)
                return;
            for (String toolBeanName : beanFactory.getBeanNamesForType(ToolDefinition.class, true, false)) {
                String callbackBeanName = toolBeanName + "AgentTool";
                if (registry.containsBeanDefinition(callbackBeanName)) {
                    continue;
                }
                ConstructorArgumentValues constructorArguments = new ConstructorArgumentValues();
                constructorArguments.addIndexedArgumentValue(0, new RuntimeBeanReference(toolBeanName));
                // 交由 Spring 按类型解析 @Primary。多个候选没有主实现时应报错，禁止按注册顺序选择权限网关。
                constructorArguments.addIndexedArgumentValue(1, new RuntimeBeanReference(ToolExecutionGateway.class));
                constructorArguments.addIndexedArgumentValue(
                        2, new RuntimeBeanReference(ToolExecutionContextProvider.class));
                RootBeanDefinition callbackDefinition = new RootBeanDefinition(AgentScopeToolAdapter.class);
                callbackDefinition.setConstructorArgumentValues(constructorArguments);
                registry.registerBeanDefinition(callbackBeanName, callbackDefinition);
            }
        }
    }
}
