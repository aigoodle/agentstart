package io.aigoodle.agent.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.aigoodle.agent.api.AgentDefinition;
import io.aigoodle.agent.api.AgentStrategyType;
import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.agent.entity.AppModelConfigEntity;
import io.aigoodle.common.exception.PlatformException;
import org.junit.jupiter.api.Test;

class AgentDefinitionFactoryTest {

    @Test
    void createsRunnableDefaultsWhenNoSidecarExists() {
        AppModelConfigService modelConfigService = mock(AppModelConfigService.class);
        AgentDefinitionFactory definitionFactory = new AgentDefinitionFactory(modelConfigService);
        AppEntity agent = agent("agent-1");
        agent.setModelProvider("openai");
        agent.setModelName("gpt-test");

        AgentDefinition definition = definitionFactory.create(agent);

        assertThat(definition.getModelProvider()).isEqualTo("openai");
        assertThat(definition.getModelName()).isEqualTo("gpt-test");
        assertThat(definition.getStrategy()).isEqualTo(AgentStrategyType.REACT);
        assertThat(definition.getMaxIterations()).isEqualTo(6);
        assertThat(definition.getMaxModelCalls()).isZero();
        assertThat(definition.getMaxToolCalls()).isZero();
        assertThat(definition.getMemoryWindow()).isEqualTo(20);
        assertThat(definition.isMemoryEnabled()).isTrue();
        assertThat(definition.getToolNames()).isEmpty();
        assertThat(definition.getModelSettings()).isEmpty();
    }

    @Test
    void acceptsHumanFriendlyStrategyNamesAndBlankJsonFields() {
        AppModelConfigService modelConfigService = mock(AppModelConfigService.class);
        AppModelConfigEntity modelConfig = new AppModelConfigEntity();
        modelConfig.setStrategy(" function-calling ");
        modelConfig.setToolNamesJson(" ");
        modelConfig.setApprovalToolsJson("");
        modelConfig.setDelegateAgentIdsJson(" ");
        modelConfig.setConfigs("");
        modelConfig.setMaxModelCalls(4);
        modelConfig.setMaxToolCalls(9);
        when(modelConfigService.findByAppId("default", "agent-1")).thenReturn(modelConfig);
        AgentDefinitionFactory definitionFactory = new AgentDefinitionFactory(modelConfigService);

        AgentDefinition definition = definitionFactory.create(agent("agent-1"));

        assertThat(definition.getStrategy()).isEqualTo(AgentStrategyType.FUNCTION_CALLING);
        assertThat(definition.getToolNames()).isEmpty();
        assertThat(definition.getApprovalRequiredTools()).isEmpty();
        assertThat(definition.getDelegateAgentIds()).isEmpty();
        assertThat(definition.getModelSettings()).isEmpty();
        assertThat(definition.getMaxModelCalls()).isEqualTo(4);
        assertThat(definition.getMaxToolCalls()).isEqualTo(9);
    }

    @Test
    void reportsUnsupportedStrategiesAsDomainErrors() {
        AppModelConfigService modelConfigService = mock(AppModelConfigService.class);
        AppModelConfigEntity modelConfig = new AppModelConfigEntity();
        modelConfig.setStrategy("guess-and-hope");
        when(modelConfigService.findByAppId("default", "agent-1")).thenReturn(modelConfig);
        AgentDefinitionFactory definitionFactory = new AgentDefinitionFactory(modelConfigService);

        assertThatThrownBy(() -> definitionFactory.create(agent("agent-1")))
                .isInstanceOfSatisfying(PlatformException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo("invalid_agent_strategy");
                    assertThat(exception).hasMessageContaining("guess-and-hope");
                });
    }

    @Test
    void sidecarModelOnlyOverridesCatalogValuesWhenItHasText() {
        AppModelConfigService modelConfigService = mock(AppModelConfigService.class);
        AppModelConfigEntity modelConfig = new AppModelConfigEntity();
        modelConfig.setModelProvider(" ");
        modelConfig.setModelName("sidecar-model");
        when(modelConfigService.findByAppId("default", "agent-1")).thenReturn(modelConfig);
        AgentDefinitionFactory definitionFactory = new AgentDefinitionFactory(modelConfigService);
        AppEntity agent = agent("agent-1");
        agent.setModelProvider("catalog-provider");
        agent.setModelName("catalog-model");

        AppEntity enriched = definitionFactory.enrich(agent);

        assertThat(enriched.getModelProvider()).isEqualTo("catalog-provider");
        assertThat(enriched.getModelName()).isEqualTo("sidecar-model");
    }

    @Test
    void restoresKnowledgeScopeAndRetrievalGuidanceFromExistingSidecarJson() {
        var configs = mock(AppModelConfigService.class);
        var sidecar = AppModelConfigFactory.from(SaveAppRequest.builder()
                .datasetIds(java.util.List.of("kb-one", "kb-two"))
                .retrievalConfig(java.util.Map.of(
                        "agentRag",
                        java.util.Map.of("promptSupplement", "优先现行规则", "maxQueries", 4, "maxRounds", 2, "topK", 5)))
                .build());
        when(configs.findByAppId("default", "agent-1")).thenReturn(sidecar);
        var definition = new AgentDefinitionFactory(configs).create(agent("agent-1"));
        assertThat(definition.getDatasetIds()).containsExactly("kb-one", "kb-two");
        assertThat(definition.getRagConfig().promptSupplement()).isEqualTo("优先现行规则");
        var snapshot = io.aigoodle.common.util.JsonUtils.parse(
                io.aigoodle.common.util.JsonUtils.toJson(definition), AgentDefinition.class);
        assertThat(snapshot.getRagConfig()).isEqualTo(definition.getRagConfig());
        assertThat(snapshot.getDatasetIds()).containsExactly("kb-one", "kb-two");
    }

    @Test
    void agentAppPersistsTheSameSelectionAndExecutionSettingsAsAWorkflowAgent() {
        var configs = mock(AppModelConfigService.class);
        var mode = java.util.Map.of(
                "tools",
                java.util.List.of(
                        java.util.Map.of("name", "search", "enabled", false),
                        java.util.Map.of("name", "mail", "enabled", true)),
                "mcpServers",
                java.util.List.of(java.util.Map.of("id", "mcp-one", "name", "业务 MCP")));
        var sidecar = AppModelConfigFactory.from(SaveAppRequest.builder()
                .agentMode(mode)
                .toolNames(java.util.List.of("search", "mail"))
                .skillIds(java.util.List.of("skill-one"))
                .datasetIds(java.util.List.of("kb-one"))
                .strategy(AgentStrategyType.FUNCTION_CALLING)
                .maxIterations(12)
                .maxModelCalls(16)
                .maxToolCalls(18)
                .memoryEnabled(false)
                .memoryWindow(25)
                .retrievalConfig(java.util.Map.of("agentRag", java.util.Map.of("promptSupplement", "按产品分别查询")))
                .build());
        when(configs.findByAppId("default", "agent-1")).thenReturn(sidecar);
        var factory = new AgentDefinitionFactory(configs);
        var definition = factory.create(agent("agent-1"));
        assertThat(definition.getToolNames()).containsExactly("mail");
        assertThat(definition.isToolSelectionConfigured()).isTrue();
        assertThat(definition.getSkillIds()).containsExactly("skill-one");
        assertThat(definition.getDatasetIds()).containsExactly("kb-one");
        assertThat(definition.getRagConfig().promptSupplement()).isEqualTo("按产品分别查询");
        assertThat(definition.getStrategy()).isEqualTo(AgentStrategyType.FUNCTION_CALLING);
        assertThat(definition.getMaxIterations()).isEqualTo(12);
        assertThat(definition.getMaxModelCalls()).isEqualTo(16);
        assertThat(definition.getMaxToolCalls()).isEqualTo(18);
        assertThat(definition.isMemoryEnabled()).isFalse();
        assertThat(definition.getMemoryWindow()).isEqualTo(25);
        var enriched = factory.enrich(agent("agent-1"));
        assertThat(enriched.getAgentModeJson()).contains("mcp-one", "search", "false");
        var snapshot = io.aigoodle.common.util.JsonUtils.parse(
                io.aigoodle.common.util.JsonUtils.toJson(definition), AgentDefinition.class);
        assertThat(snapshot.isToolSelectionConfigured()).isTrue();
        assertThat(snapshot.getToolNames()).containsExactly("mail");
    }

    private static AppEntity agent(String agentId) {
        AppEntity agent = new AppEntity();
        agent.setId(agentId);
        agent.setTenantId("default");
        agent.setName("Researcher");
        return agent;
    }
}
