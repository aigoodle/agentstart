package io.aigoodle.connector.persistence;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.aigoodle.persistence.entity.BaseEntity;
import java.time.LocalDateTime;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("agent_connector_connection")
public class ConnectorConnectionEntity extends BaseEntity {
    private String installationId;
    private String name;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String encryptedCredentials;
    private String encryptedConfig;
    private String status;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Boolean defaultConnection;

    private LocalDateTime expiresAt;
    private LocalDateTime lastTestedAt;
}
