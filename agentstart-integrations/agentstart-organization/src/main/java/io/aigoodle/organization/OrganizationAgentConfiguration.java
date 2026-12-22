package io.aigoodle.organization;

import io.aigoodle.agent.runtime.AgentRuntimeRegistry;
import io.aigoodle.agent.service.AgentService;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.channel.ChannelAgentBindingService;
import io.aigoodle.common.directory.DepartmentDirectoryProvider;
import io.aigoodle.common.directory.UserDirectoryProvider;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.tool.execution.ToolExecutionPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class OrganizationAgentConfiguration {
    @Bean
    OrganizationAgentService organizationAgentService(
            JdbcTemplate jdbc,
            UserDirectoryProvider users,
            DepartmentDirectoryProvider departments,
            ChannelAgentBindingService bindings,
            AgentVersionService versions,
            AgentRuntimeRegistry runtime,
            MemoryManager memory,
            AgentService agents) {
        return new OrganizationAgentService(jdbc, users, departments, bindings, versions, runtime, memory, agents);
    }

    @Bean
    ToolExecutionPolicy organizationAgentToolPolicy() {
        return new OrganizationAgentToolPolicy();
    }
}
