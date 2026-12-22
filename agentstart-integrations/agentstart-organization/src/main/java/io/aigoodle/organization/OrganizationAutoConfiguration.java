package io.aigoodle.organization;

import io.aigoodle.common.directory.*;
import io.aigoodle.workflow.service.PersistentWorkflowRunner;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(
        afterName = {
            "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
            "io.aigoodle.channel.config.GoodleChannelAutoConfiguration",
            "io.aigoodle.agent.config.AgentRuntimeAutoConfiguration",
            "io.aigoodle.workflow.config.GoodleWorkflowAutoConfiguration"
        })
@ConditionalOnProperty(
        prefix = "spring-agent.organization",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@ConditionalOnBean(DataSource.class)
@EnableConfigurationProperties(OrganizationProperties.class)
@EnableScheduling
@Import(OrganizationAgentConfiguration.class)
public class OrganizationAutoConfiguration {
    @Bean
    OrganizationDirectory organizationDirectory(UserDirectoryProvider users, DepartmentDirectoryProvider departments) {
        return new OrganizationDirectory(users, departments);
    }

    @Bean
    OrganizationStore organizationStore(
            JdbcTemplate jdbc,
            PlatformTransactionManager manager,
            @Value("${spring-agent.organization.initialize-schema:true}") boolean initialize) {
        if (initialize)
            new ResourceDatabasePopulator(
                            new ClassPathResource("db/organization-schema.sql"),
                            new ClassPathResource("db/organization-agent-schema.sql"),
                            new ClassPathResource("db/organization-launch-schema.sql"))
                    .execute(jdbc.getDataSource());
        return new OrganizationStore(jdbc, new TransactionTemplate(manager));
    }

    @Bean
    OrganizationMessages organizationMessages(
            OrganizationStore store, OrganizationDirectory directory, OrganizationAgentService agents) {
        return new OrganizationMessages(store, directory, agents);
    }

    @Bean
    OrganizationWork organizationWork(
            OrganizationStore store,
            OrganizationDirectory directory,
            OrganizationMessages messages,
            OrganizationAgentService agents,
            ObjectProvider<PersistentWorkflowRunner> runner) {
        return new OrganizationWork(store, directory, messages, agents, runner::getObject);
    }

    @Bean
    OrganizationFlowLaunch organizationFlowLaunch(
            OrganizationStore store,
            OrganizationDirectory directory,
            OrganizationMessages messages,
            io.aigoodle.agent.service.AppService apps,
            io.aigoodle.workflow.service.WorkflowService workflows) {
        return new OrganizationFlowLaunch(store, directory, messages, apps, workflows);
    }

    @Bean
    OrganizationWorker organizationWorker(
            OrganizationStore store,
            OrganizationDirectory directory,
            OrganizationMessages messages,
            OrganizationWork work,
            OrganizationAgentService agents) {
        return new OrganizationWorker(store, directory, messages, work, agents);
    }
}
