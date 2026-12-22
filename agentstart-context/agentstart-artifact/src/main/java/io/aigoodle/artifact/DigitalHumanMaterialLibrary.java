package io.aigoodle.artifact;

import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A personal collection of existing artifacts. Only references and labels are stored here. */
public final class DigitalHumanMaterialLibrary {
    public record Material(String artifactId, String name, long createdAt, long updatedAt) {}

    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private final ArtifactService artifacts;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public DigitalHumanMaterialLibrary(DataSource source, ArtifactService artifacts) {
        this.artifacts = artifacts;
        jdbc = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new JdbcTransactionManager(source));
    }

    public List<Material> list(String tenant, String owner, int limit, int offset, String query) {
        requireOwner(tenant, owner);
        String term = query == null ? "" : query.strip();
        if (term.length() > 80) return List.of();
        return jdbc.query(
                """
                SELECT m.artifact_id, m.name, m.created_at, m.updated_at
                FROM digital_human_material m JOIN generated_artifact a
                  ON a.id=m.artifact_id AND a.tenant_id=m.tenant_id AND a.owner_id=m.owner_id
                WHERE m.tenant_id=? AND m.owner_id=? AND a.status='READY'
                  AND POSITION(LOWER(?) IN LOWER(m.name)) > 0
                ORDER BY m.updated_at DESC, m.artifact_id DESC LIMIT ? OFFSET ?
                """,
                (rs, row) -> new Material(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)),
                tenant,
                owner,
                term,
                Math.clamp(limit, 1, 200),
                Math.max(0, offset));
    }

    public Material save(String tenant, String owner, String artifactId, String name) {
        requireOwner(tenant, owner);
        String label = name == null ? "" : name.strip();
        if (label.isEmpty() || label.length() > 80 || label.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("素材名称须为 1 到 80 个字符，且不能包含换行或控制字符。");
        }
        Artifact image = artifacts.get(tenant, owner, artifactId);
        if (!"READY".equals(image.status())
                || !"image".equals(image.kind())
                || !IMAGE_TYPES.contains(image.mimeType())) {
            throw new IllegalArgumentException("请选择已保存的 JPG、PNG 或 WebP 图片。");
        }
        return transaction.execute(status -> {
            // Lock the stable parent row, including when concurrent first-time saves have no entry yet.
            jdbc.queryForObject(
                    "SELECT id FROM generated_artifact WHERE tenant_id=? AND owner_id=? AND id=? AND status='READY' FOR UPDATE",
                    String.class,
                    tenant,
                    owner,
                    artifactId);
            long now = System.currentTimeMillis();
            int changed = jdbc.update(
                    "UPDATE digital_human_material SET name=?, updated_at=? WHERE tenant_id=? AND owner_id=? AND artifact_id=?",
                    label,
                    now,
                    tenant,
                    owner,
                    artifactId);
            if (changed == 0) {
                jdbc.update(
                        "INSERT INTO digital_human_material(tenant_id,owner_id,artifact_id,name,created_at,updated_at) VALUES(?,?,?,?,?,?)",
                        tenant,
                        owner,
                        artifactId,
                        label,
                        now,
                        now);
                return new Material(artifactId, label, now, now);
            }
            long created = jdbc.queryForObject(
                    "SELECT created_at FROM digital_human_material WHERE tenant_id=? AND owner_id=? AND artifact_id=?",
                    Long.class,
                    tenant,
                    owner,
                    artifactId);
            return new Material(artifactId, label, created, now);
        });
    }

    public void remove(String tenant, String owner, String artifactId) {
        requireOwner(tenant, owner);
        jdbc.update(
                "DELETE FROM digital_human_material WHERE tenant_id=? AND owner_id=? AND artifact_id=?",
                tenant,
                owner,
                artifactId);
    }

    private static void requireOwner(String tenant, String owner) {
        if (tenant == null || tenant.isBlank() || owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("请先登录再管理个人素材。");
        }
    }
}
