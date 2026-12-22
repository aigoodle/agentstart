package io.aigoodle.organization;

import io.aigoodle.common.directory.*;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Fallback;

@AutoConfiguration(beforeName = "io.aigoodle.agent.config.AgentRuntimeAutoConfiguration")
@ConditionalOnProperty(
        prefix = "spring-agent.organization",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(OrganizationProperties.class)
public class OrganizationDirectoryAutoConfiguration {
    @Fallback
    @Bean
    @ConditionalOnMissingBean(DepartmentDirectoryProvider.class)
    DepartmentDirectoryProvider organizationDepartments(OrganizationProperties config) {
        return new ConfiguredDirectory.Departments(config);
    }

    @Bean
    @ConditionalOnMissingBean(UserDirectoryProvider.class)
    UserDirectoryProvider organizationUsers(
            OrganizationProperties config,
            DepartmentDirectoryProvider departments,
            @Value("${spring-agent.demo.enabled:false}") boolean demo,
            @Value("${spring-agent.demo.user-id:demo-user}") String id,
            @Value("${spring-agent.demo.tenant-id:default}") String tenant,
            @Value("${spring-agent.demo.username:Demo Administrator}") String name) {
        var users = new ConfiguredDirectory.Users(
                config,
                demo
                        ? new UserInfo(
                                id, tenant, name, name, null, null, null, null, null, Set.of(), Set.of(), "ACTIVE")
                        : null);
        users.setDepartments(departments);
        return users;
    }
}
