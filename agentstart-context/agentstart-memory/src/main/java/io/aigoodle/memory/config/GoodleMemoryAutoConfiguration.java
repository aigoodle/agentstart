package io.aigoodle.memory.config;

import io.aigoodle.memory.LayeredMemoryManager;
import io.aigoodle.memory.LongTermMemoryIndex;
import io.aigoodle.memory.MemoryInspector;
import io.aigoodle.memory.MemoryMaintenance;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.memory.MemoryStore;
import io.aigoodle.memory.WorkspaceMemoryReader;
import io.aigoodle.memory.extraction.MemoryExtractor;
import io.aigoodle.memory.extraction.RuleBasedMemoryExtractor;
import io.aigoodle.memory.mapper.MemoryInspectionMapper;
import io.aigoodle.memory.mapper.MemoryMapper;
import io.aigoodle.memory.store.JdbcMemoryInspector;
import io.aigoodle.memory.store.JdbcMemoryStore;
import java.util.List;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = io.aigoodle.persistence.TenantPersistenceAutoConfiguration.class)
@EnableConfigurationProperties(MemoryProperties.class)
@MapperScan("io.aigoodle.memory.mapper")
public class GoodleMemoryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(MemoryStore.class)
    public JdbcMemoryStore memoryStore(
            MemoryMapper mapper, ObjectProvider<LongTermMemoryIndex> indexes, MemoryProperties properties) {
        LongTermMemoryIndex index = indexes.getIfAvailable();
        if (!java.util.Set.of("jdbc", "pgvector").contains(properties.getVectorStore()))
            throw new IllegalArgumentException(
                    "Unsupported personal memory vector store: " + properties.getVectorStore());
        if ("pgvector".equals(properties.getVectorStore()) && index == null)
            throw new IllegalStateException(
                    "pgvector personal memory requires agentstart-store-pgvector and a configured embedding model");
        return new JdbcMemoryStore(mapper, index);
    }

    @Bean
    @ConditionalOnBean(JdbcMemoryStore.class)
    @ConditionalOnMissingBean(MemoryInspector.class)
    public MemoryInspector memoryInspector(
            MemoryInspectionMapper mapper, ObjectProvider<WorkspaceMemoryReader> workspaces) {
        return new JdbcMemoryInspector(mapper, workspaces.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean
    public MemoryExtractor ruleBasedMemoryExtractor() {
        return new RuleBasedMemoryExtractor();
    }

    @Bean
    @ConditionalOnMissingBean
    public MemoryManager memoryManager(
            MemoryStore store,
            MemoryProperties properties,
            List<MemoryExtractor> extractors,
            List<io.aigoodle.memory.MemoryForgetListener> forgetListeners) {
        return new LayeredMemoryManager(store, properties, extractors, forgetListeners);
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.scheduling.annotation.EnableScheduling
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            prefix = "spring-agent.memory.maintenance",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    static class ScheduledMaintenance {
        @Bean
        MaintenanceJob memoryMaintenanceJob(MemoryMaintenance maintenance, MemoryManager manager) {
            return new MaintenanceJob(maintenance, manager);
        }
    }

    static class MaintenanceJob {
        private final MemoryMaintenance maintenance;
        private final MemoryManager manager;

        MaintenanceJob(MemoryMaintenance maintenance, MemoryManager manager) {
            this.maintenance = maintenance;
            this.manager = manager;
        }

        @org.springframework.scheduling.annotation.Scheduled(
                fixedDelayString = "${spring-agent.memory.maintenance.interval:PT30S}",
                initialDelayString = "${spring-agent.memory.maintenance.interval:PT30S}")
        public void run() {
            maintenance.runOnce();
            if (manager instanceof LayeredMemoryManager layered) layered.purgeWorkingMemory();
        }
    }

    @Bean
    @ConditionalOnMissingBean
    public MemoryMaintenance memoryMaintenance(MemoryStore store) {
        return new MemoryMaintenance(store);
    }
}
