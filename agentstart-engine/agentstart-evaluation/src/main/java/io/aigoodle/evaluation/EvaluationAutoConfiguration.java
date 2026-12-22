package io.aigoodle.evaluation;

import io.aigoodle.evaluation.runner.PlatformTargets;
import io.aigoodle.evaluation.runner.PlatformTargetsConfiguration;
import io.aigoodle.evaluation.scoring.EvaluationScoring;
import io.aigoodle.model.service.ModelService;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(
        afterName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "io.aigoodle.agent.config.AgentRuntimeAutoConfiguration",
            "io.aigoodle.workflow.config.GoodleWorkflowAutoConfiguration",
            "io.aigoodle.knowledge.config.GoodleKnowledgeAutoConfiguration"
        })
@ConditionalOnBean(DataSource.class)
@ConditionalOnProperty(
        prefix = "spring-agent.evaluation",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@Import(PlatformTargetsConfiguration.class)
public class EvaluationAutoConfiguration {
    @Bean
    EvaluationPublicationCheck evaluationPublicationCheck(
            org.springframework.core.env.Environment environment, EvaluationService service) {
        return new EvaluationPublicationCheck(environment, service);
    }

    @Bean
    @ConditionalOnMissingBean
    EvaluationScoring evaluationScoring() {
        return new EvaluationScoring();
    }

    @Bean
    EvaluationSets evaluationSets(
            DataSource source,
            EvaluationScoring scoring,
            @Value("${spring-agent.evaluation.initialize-schema:true}") boolean initialize) {
        if (initialize)
            new ResourceDatabasePopulator(new ClassPathResource("db/evaluation-schema.sql")).execute(source);
        return new EvaluationSets(
                new JdbcTemplate(source), new TransactionTemplate(new JdbcTransactionManager(source)), scoring);
    }

    @Bean
    @ConditionalOnMissingBean
    EvaluationService evaluationService(
            DataSource source,
            EvaluationSets sets,
            PlatformTargets targets,
            ObjectProvider<ModelService> models,
            EvaluationScoring scoring,
            @Value("${spring-agent.evaluation.parallelism:3}") int parallelism) {
        var store = new EvaluationStore(
                new JdbcTemplate(source), new TransactionTemplate(new JdbcTransactionManager(source)));
        var plan = new EvaluationPlan(sets, targets, scoring, new EvaluationJudge(models.getIfAvailable()));
        return new EvaluationService(store, plan, parallelism);
    }
}
