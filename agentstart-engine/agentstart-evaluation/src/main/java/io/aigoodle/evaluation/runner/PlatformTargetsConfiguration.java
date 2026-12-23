package io.aigoodle.evaluation.runner;

import io.aigoodle.agent.runtime.IsolatedAgentRuntimeFactory;
import io.aigoodle.agent.service.AgentService;
import io.aigoodle.agent.service.AgentVersionService;
import io.aigoodle.knowledge.index.VectorStoreManager;
import io.aigoodle.knowledge.service.DatasetService;
import io.aigoodle.knowledge.service.KnowledgeService;
import io.aigoodle.model.service.ModelService;
import io.aigoodle.model.service.PromptTemplateService;
import io.aigoodle.rag.spi.RagPipeline;
import io.aigoodle.skill.service.SkillResolver;
import io.aigoodle.tool.ToolRegistry;
import io.aigoodle.workflow.service.WorkflowService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class PlatformTargetsConfiguration {
    @Bean
    @ConditionalOnMissingBean
    PlatformTargets platformTargets(
            ObjectProvider<AgentService> apps,
            ObjectProvider<IsolatedAgentRuntimeFactory> runtimes,
            ObjectProvider<AgentVersionService> versions,
            ObjectProvider<WorkflowService> workflows,
            ObjectProvider<DatasetService> datasets,
            ObjectProvider<KnowledgeService> knowledge,
            ObjectProvider<VectorStoreManager> stores,
            ObjectProvider<RagPipeline> pipeline,
            ObjectProvider<ModelService> models,
            ObjectProvider<PromptTemplateService> prompts,
            ObjectProvider<ToolRegistry> tools,
            ObjectProvider<SkillResolver> skills,
            ObjectProvider<JdbcTemplate> jdbc) {
        var data = new KnowledgeTarget(
                datasets.getIfAvailable(),
                knowledge.getIfAvailable(),
                stores.getIfAvailable(),
                pipeline.getIfAvailable(),
                models.getIfAvailable(),
                jdbc.getIfAvailable());
        var workflow =
                new WorkflowTarget(workflows.getIfAvailable(), models.getIfAvailable(), prompts.getIfAvailable(), data);
        var agent = new AgentTarget(
                apps.getIfAvailable(),
                versions.getIfAvailable(),
                models.getIfAvailable(),
                runtimes.getIfAvailable(),
                tools.getIfAvailable(),
                skills.getIfAvailable(SkillResolver::none),
                data);
        return new PlatformTargets(apps.getIfAvailable(), data, workflow, agent);
    }
}
