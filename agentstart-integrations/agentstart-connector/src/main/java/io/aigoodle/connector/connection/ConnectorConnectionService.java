package io.aigoodle.connector.connection;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import io.aigoodle.common.crypto.TenantSecretCodec;
import io.aigoodle.connector.ConnectorException;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.persistence.ConnectorConnectionEntity;
import io.aigoodle.connector.persistence.ConnectorConnectionMapper;
import io.aigoodle.connector.persistence.ConnectorInstallationEntity;
import io.aigoodle.connector.persistence.ConnectorInstallationMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.transaction.annotation.Transactional;

/** Tenant-scoped encrypted connection storage shared by every provider. */
public class ConnectorConnectionService {
    public record SaveConnectionRequest(
            String id,
            String tenantId,
            String installationId,
            String name,
            Map<String, Object> credentials,
            Map<String, Object> config) {}

    public record ConnectionView(
            String id,
            String tenantId,
            String installationId,
            String name,
            String status,
            boolean credentialsConfigured,
            boolean defaultConnection) {
        public ConnectionView(String id, String tenantId, String installationId, String name, String status,
                boolean credentialsConfigured) {
            this(id, tenantId, installationId, name, status, credentialsConfigured, false);
        }
    }

    private final ConnectorConnectionMapper mapper;
    private final TenantSecretCodec codec;
    private final ConnectorInstallationMapper installations;
    private final List<ConnectorConfigurationPolicy> policies;

    public ConnectorConnectionService(ConnectorConnectionMapper mapper, TenantSecretCodec codec) {
        this(mapper, codec, null, List.of());
    }

    public ConnectorConnectionService(ConnectorConnectionMapper mapper, TenantSecretCodec codec,
            ConnectorInstallationMapper installations, List<ConnectorConfigurationPolicy> policies) {
        this.mapper = mapper;
        this.codec = codec;
        this.installations = installations;
        this.policies = List.copyOf(policies);
    }

    public ConnectionView save(SaveConnectionRequest request) {
        String tenantId = tenant(request.tenantId());
        ConnectorConnectionEntity entity =
                request.id() == null ? new ConnectorConnectionEntity() : requireOwned(request.id(), tenantId);
        entity.setTenantId(tenantId);
        String installation = required(request.installationId(), "installationId");
        if (entity.getId() != null && !installation.equals(entity.getInstallationId()))
            throw new IllegalArgumentException("不允许将连接移到其他插件");
        entity.setInstallationId(installation);
        entity.setName(required(request.name(), "name"));
        var policy = policy(entity);
        if (policy != null) {
            var previous = codec.decode(tenantId, entity.getEncryptedConfig());
            var next = request.config() == null ? previous : request.config();
            var credentials = request.credentials() == null
                    ? codec.decode(tenantId, entity.getEncryptedCredentials()) : request.credentials();
            if (request.credentials() == null && !credentials.isEmpty() && !previous.equals(next))
                throw new IllegalArgumentException("服务配置已变更，请重新填写凭证");
            policy.validate(next, credentials);
        }
        if (request.credentials() != null)
            entity.setEncryptedCredentials(codec.encode(tenantId, request.credentials()));
        if (request.config() != null) entity.setEncryptedConfig(codec.encode(tenantId, request.config()));
        if (entity.getStatus() == null) entity.setStatus("CONFIGURED");
        if (entity.getId() == null) mapper.insert(entity);
        else updateOwned(entity);
        return view(entity);
    }

    private ConnectorConfigurationPolicy policy(ConnectorConnectionEntity entity) {
        if (installations == null) return null;
        var installation = installations.selectOne(new LambdaQueryWrapper<ConnectorInstallationEntity>()
                .eq(ConnectorInstallationEntity::getTenantId, entity.getTenantId())
                .eq(ConnectorInstallationEntity::getId, entity.getInstallationId()));
        if (installation == null) throw new IllegalArgumentException("当前租户未配置此插件");
        var key = new ConnectorKey(installation.getProvider(), installation.getConnectorId());
        return policies.stream().filter(item -> item.key().equals(key)).findFirst().orElse(null);
    }

    public Map<String, Object> publicConfiguration(String id, String tenantId) {
        var entity = requireOwned(id, tenant(tenantId));
        var policy = policy(entity);
        return policy == null ? Map.of()
                : policy.publicConfiguration(codec.decode(entity.getTenantId(), entity.getEncryptedConfig()));
    }

    @Transactional
    public void setDefault(String id, String tenantId) {
        var selected = requireOwned(id, tenant(tenantId));
        if (!"CONFIGURED".equals(selected.getStatus())) throw new IllegalArgumentException("仅可选择已配置的连接");
        mapper.update(null, new LambdaUpdateWrapper<ConnectorConnectionEntity>()
                .eq(ConnectorConnectionEntity::getTenantId, selected.getTenantId())
                .eq(ConnectorConnectionEntity::getInstallationId, selected.getInstallationId())
                .eq(ConnectorConnectionEntity::getDefaultConnection, true)
                .set(ConnectorConnectionEntity::getDefaultConnection, null));
        int changed = mapper.update(null, new LambdaUpdateWrapper<ConnectorConnectionEntity>()
                .eq(ConnectorConnectionEntity::getTenantId, selected.getTenantId())
                .eq(ConnectorConnectionEntity::getInstallationId, selected.getInstallationId())
                .eq(ConnectorConnectionEntity::getId, selected.getId())
                .eq(ConnectorConnectionEntity::getStatus, "CONFIGURED")
                .set(ConnectorConnectionEntity::getDefaultConnection, true));
        if (changed != 1) throw new IllegalStateException("连接已发生变化，请刷新后重试");
    }

    public List<ConnectionView> list(String tenantId) {
        return mapper
                .selectList(new LambdaQueryWrapper<ConnectorConnectionEntity>()
                        .eq(ConnectorConnectionEntity::getTenantId, tenant(tenantId)))
                .stream()
                .map(ConnectorConnectionService::view)
                .toList();
    }

    /** Only public model identity is returned; credentials and other configuration stay encrypted. */
    public Map<String, Object> modelConfiguration(String id, String tenantId) {
        ConnectorConnectionEntity entity = requireOwned(id, tenant(tenantId));
        var config = codec.decode(entity.getTenantId(), entity.getEncryptedConfig());
        var result = new java.util.LinkedHashMap<String, Object>();
        for (String field : java.util.List.of("defaultModel", "ttsModel", "sttModel")) {
            if (!(config.get(field) instanceof Map<?, ?> model)) continue;
            var identity = new java.util.LinkedHashMap<String, Object>();
            for (String key : java.util.List.of("modelId", "providerName", "modelProvider", "modelName", "modelType", "provider")) {
                if (model.get(key) instanceof String value) identity.put(key, value);
            }
            result.put(field, identity);
        }
        return result;
    }

    public Map<String, Object> credentials(String id, String tenantId) {
        ConnectorConnectionEntity entity = requireOwned(id, tenant(tenantId));
        return codec.decode(entity.getTenantId(), entity.getEncryptedCredentials());
    }

    /** Decrypted configuration for a provider after validating its installation binding. */
    public ResolvedConnection resolve(String id, String tenantId, String installationId) {
        ConnectorConnectionEntity entity = requireOwned(id, tenant(tenantId));
        if (!java.util.Objects.equals(entity.getInstallationId(), installationId))
            throw new ConnectorException("connector_connection_mismatch", "Connection belongs to another installation");
        if (!"CONFIGURED".equals(entity.getStatus()))
            throw new ConnectorException("connector_connection_invalid", "Connection is not configured");
        return new ResolvedConnection(
                codec.decode(entity.getTenantId(), entity.getEncryptedConfig()),
                codec.decode(entity.getTenantId(), entity.getEncryptedCredentials()));
    }

    public record ResolvedConnection(Map<String, Object> configuration, Map<String, Object> credentials) {
        @Override
        public String toString() {
            return "ResolvedConnection[<redacted>]";
        }
    }

    /** Validates ownership and decryptability without leaking any secret value. */
    public ConnectionTestResult test(String id, String tenantId) {
        ConnectorConnectionEntity entity = requireOwned(id, tenant(tenantId));
        try {
            var credentials = codec.decode(entity.getTenantId(), entity.getEncryptedCredentials());
            var config = codec.decode(entity.getTenantId(), entity.getEncryptedConfig());
            var policy = policy(entity);
            if (policy != null) policy.validate(config, credentials);
            entity.setStatus("CONFIGURED");
            entity.setLastTestedAt(LocalDateTime.now());
            updateOwned(entity);
            return new ConnectionTestResult(true, "configuration_valid", "连接配置可读取；外部连通性由具体 Action 测试确认");
        } catch (RuntimeException ex) {
            entity.setStatus("INVALID");
            entity.setLastTestedAt(LocalDateTime.now());
            updateOwned(entity);
            return new ConnectionTestResult(false, "configuration_invalid", "连接配置或凭证无效");
        }
    }

    public record ConnectionTestResult(boolean success, String code, String message) {}

    public void delete(String id, String tenantId) {
        ConnectorConnectionEntity entity = requireOwned(id, tenant(tenantId));
        mapper.delete(new LambdaQueryWrapper<ConnectorConnectionEntity>()
                .eq(ConnectorConnectionEntity::getTenantId, entity.getTenantId())
                .eq(ConnectorConnectionEntity::getId, entity.getId()));
    }

    private ConnectorConnectionEntity requireOwned(String id, String tenantId) {
        ConnectorConnectionEntity entity = mapper.selectOne(new LambdaQueryWrapper<ConnectorConnectionEntity>()
                .eq(ConnectorConnectionEntity::getTenantId, tenantId)
                .eq(ConnectorConnectionEntity::getId, id)
                .last("LIMIT 1"));
        if (entity == null) {
            throw new ConnectorException("connector_connection_not_found", "Connector connection not found");
        }
        return entity;
    }

    private void updateOwned(ConnectorConnectionEntity entity) {
        mapper.update(
                entity,
                new LambdaUpdateWrapper<ConnectorConnectionEntity>()
                        .eq(ConnectorConnectionEntity::getTenantId, entity.getTenantId())
                        .eq(ConnectorConnectionEntity::getId, entity.getId()));
    }

    private static ConnectionView view(ConnectorConnectionEntity entity) {
        return new ConnectionView(
                entity.getId(),
                entity.getTenantId(),
                entity.getInstallationId(),
                entity.getName(),
                entity.getStatus(),
                entity.getEncryptedCredentials() != null,
                Boolean.TRUE.equals(entity.getDefaultConnection()));
    }

    private static String tenant(String value) {
        return value == null || value.isBlank() ? "default" : value;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        return value.trim();
    }
}
