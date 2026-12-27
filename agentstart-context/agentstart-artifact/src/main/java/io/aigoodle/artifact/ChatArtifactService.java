package io.aigoodle.artifact;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Immutable, conversation-scoped message references to files in the shared artifact store. */
public final class ChatArtifactService {
    public record Scope(String tenant, String owner, String appId, String conversationId) {
        public Scope {
            require(tenant, 128);
            require(owner, 128);
            require(conversationId, 256);
            if (appId != null && appId.length() > 256) throw new IllegalArgumentException("Invalid application ID");
        }

        private String appKey() {
            return appId == null ? "" : appId;
        }
    }

    public record Ref(
            String refId, String documentId, int version, String artifactId, String filename,
            String mimeType, long byteSize, String renderer, String title) {}

    public static final class VersionConflictException extends IllegalStateException {
        public VersionConflictException() {
            super("该文件已有新版本，请基于最新版本重试。");
        }
    }

    private static final int MAX_REPLY_BYTES = 64 * 1024;
    private static final String CARD_PREFIX = "<agent-file data-ref-id=\"";
    private static final String SELECT = """
            SELECT r.ref_id, r.document_id, r.version_no, r.artifact_id, a.filename,
                   a.mime_type, a.byte_size, r.renderer, r.title
            FROM chat_artifact_ref r JOIN generated_artifact a
              ON a.id=r.artifact_id AND a.tenant_id=r.tenant_id AND a.owner_id=r.owner_id
            WHERE a.status='READY' AND r.tenant_id=? AND r.owner_id=?
            """;
    private static final String SCOPED = SELECT + " AND r.app_id=? AND r.conversation_id=?";
    private static final RowMapper<Ref> ROW = (rs, row) -> new Ref(
            rs.getString("ref_id"), rs.getString("document_id"), rs.getInt("version_no"),
            rs.getString("artifact_id"), rs.getString("filename"), rs.getString("mime_type"),
            rs.getLong("byte_size"), rs.getString("renderer"), rs.getString("title"));
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ArtifactService artifacts;

    public ChatArtifactService(DataSource source, ArtifactService artifacts) {
        this.artifacts = artifacts;
        jdbc = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new JdbcTransactionManager(source));
        // Duplicate reservations roll back to a savepoint when called inside another JDBC transaction.
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    public Ref save(
            Scope scope, String turnId, int slot, String filename, String mimeType, String renderer,
            String title, byte[] content, String baseRefId) {
        require(filename, 512);
        require(mimeType, 128);
        if (renderer == null || !renderer.matches("[a-zA-Z][a-zA-Z0-9_.:-]{0,127}"))
            throw new IllegalArgumentException("Invalid chat artifact renderer");
        if (content == null || content.length == 0) throw new IllegalArgumentException("文件内容不能为空。");
        String label = title == null || title.isBlank() ? filename : title;
        require(label, 512);
        String hash = fingerprint(content, "save", filename, mimeType, renderer, label, baseRefId);
        return publish(scope, turnId, slot, renderer, label, hash, baseRefId, () -> artifacts.storeBytes(
                        scope.tenant(), scope.owner(), scope.conversationId(), "chat.output", label, filename,
                        mimeType, content, new ArtifactService.LocalOrigin(scope.appId(), turnId, null, null))
                .artifactId());
    }

    /** Bind a trusted output from this conversation. Never import URLs or references from arbitrary model text. */
    public Ref bind(Scope scope, String turnId, int slot, String artifactId) {
        Artifact file = artifacts.conversationOutput(
                scope.tenant(), scope.owner(), scope.appId(), scope.conversationId(), artifactId);
        String renderer = "text/html".equals(file.mimeType()) ? "html" : "file";
        return publish(scope, turnId, slot, renderer, file.title(), fingerprint(new byte[0], "bind", artifactId),
                null, () -> artifactId);
    }

    private Ref publish(
            Scope scope, String turnId, int slot, String renderer, String title,
            String hash, String baseRefId, Supplier<String> store) {
        require(turnId, 256);
        if (slot < 0) throw new IllegalArgumentException("Invalid output slot");
        Ref base = baseRefId == null ? null : resolve(scope, baseRefId);
        String refId = UUID.randomUUID().toString();
        String document = base == null ? UUID.randomUUID().toString() : base.documentId();
        int version = base == null ? 1 : base.version() + 1;
        try {
            return transaction.execute(status -> {
                // Both a replay and a concurrent edit must lose their reservation before writing any bytes.
                jdbc.update("""
                        INSERT INTO chat_artifact_ref
                        (ref_id,document_id,version_no,base_ref_id,tenant_id,owner_id,app_id,conversation_id,
                         turn_id,slot_no,renderer,title,request_hash,created_at)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """, refId, document, version, baseRefId, scope.tenant(), scope.owner(), scope.appKey(),
                        scope.conversationId(), turnId, slot, renderer, title, hash, System.currentTimeMillis());
                String id = store.get();
                jdbc.update("UPDATE chat_artifact_ref SET artifact_id=? WHERE ref_id=?", id, refId);
                return resolve(scope, refId);
            });
        } catch (DuplicateKeyException duplicate) {
            var rows = jdbc.query("""
                    SELECT ref_id,request_hash FROM chat_artifact_ref
                    WHERE tenant_id=? AND owner_id=? AND app_id=? AND conversation_id=? AND turn_id=? AND slot_no=?
                    """, (rs, n) -> {
                if (!hash.equals(rs.getString("request_hash")))
                    throw new IllegalArgumentException("同一条消息的文件位置已用于其他内容。");
                return rs.getString("ref_id");
            }, scope.tenant(), scope.owner(), scope.appKey(), scope.conversationId(), turnId, slot);
            if (!rows.isEmpty()) return resolve(scope, rows.getFirst());
            if (base != null) throw new VersionConflictException();
            throw duplicate;
        }
    }

    public Ref resolve(Scope scope, String refId) {
        return jdbc.query(SCOPED + " AND r.ref_id=?", ROW, scope.tenant(), scope.owner(),
                        scope.appKey(), scope.conversationId(), refId)
                .stream().findFirst().orElseThrow(ChatArtifactService::missing);
    }

    public List<Ref> versions(Scope scope, String refId) {
        return versions(scope, refId, false);
    }

    /** The model must not pick up older versions saved while conversation memory was disabled. */
    public List<Ref> recalledVersions(Scope scope, String refId) {
        return versions(scope, refId, true);
    }

    private List<Ref> versions(Scope scope, String refId, boolean recalledOnly) {
        String document = resolve(scope, refId).documentId();
        String permitted = recalledOnly ? " AND r.recall_enabled=TRUE" : "";
        return jdbc.query(SCOPED + " AND r.document_id=?" + permitted + " ORDER BY r.version_no DESC", ROW,
                scope.tenant(), scope.owner(), scope.appKey(), scope.conversationId(), document);
    }

    /** Browser access has only a random reference and a trusted session identity. */
    public Scope ownerScope(String tenant, String owner, String refId) {
        return jdbc.query("""
                SELECT app_id,conversation_id FROM chat_artifact_ref
                WHERE tenant_id=? AND owner_id=? AND ref_id=?
                """, (rs, n) -> new Scope(tenant, owner, rs.getString("app_id"), rs.getString("conversation_id")),
                        tenant, owner, refId)
                .stream().findFirst().orElseThrow(ChatArtifactService::missing);
    }

    /** Only a message actually committed to conversation memory may participate in implicit lookup. */
    public void enableRecall(Scope scope, String refId) {
        if (jdbc.update("""
                UPDATE chat_artifact_ref SET recall_enabled=TRUE
                WHERE tenant_id=? AND owner_id=? AND app_id=? AND conversation_id=? AND ref_id=?
                """, scope.tenant(), scope.owner(), scope.appKey(), scope.conversationId(), refId) != 1)
            throw missing();
    }

    public List<Ref> recent(Scope scope, int limit) {
        if (limit <= 0) return List.of();
        return jdbc.query(SCOPED + """
                 AND r.recall_enabled=TRUE AND NOT EXISTS (
                     SELECT 1 FROM chat_artifact_ref newer
                     WHERE newer.document_id=r.document_id AND newer.version_no>r.version_no)
                 ORDER BY r.created_at DESC,r.slot_no DESC,r.ref_id DESC LIMIT ?
                """, ROW, scope.tenant(), scope.owner(), scope.appKey(), scope.conversationId(), Math.min(limit, 200));
    }

    /** Associate the projected reply with a completed workflow run, independent of automatic model recall. */
    public void linkReply(Scope scope, String turnId, String runId, String body) {
        if (runId == null || runId.isBlank() || runId.length() > 256 || body == null
                || body.length() > MAX_REPLY_BYTES || !body.contains(CARD_PREFIX)
                || body.getBytes(StandardCharsets.UTF_8).length > MAX_REPLY_BYTES) return;
        List<String> refs = jdbc.queryForList("""
                SELECT ref_id FROM chat_artifact_ref
                WHERE tenant_id=? AND owner_id=? AND app_id=? AND conversation_id=?
                  AND turn_id=? AND artifact_id IS NOT NULL ORDER BY slot_no
                """, String.class, scope.tenant(), scope.owner(), scope.appKey(), scope.conversationId(), turnId);
        if (refs.stream().noneMatch(id -> body.contains(CARD_PREFIX + id + "\""))) return;
        // The first successful slot may follow an invalid file. Replays never duplicate the message.
        jdbc.update("""
                UPDATE chat_artifact_ref SET reply_run_id=?,reply_body=?,reply_order=?
                WHERE ref_id=? AND reply_run_id IS NULL
                """, runId, body, com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), refs.getFirst());
    }

    /** Retrieve only the most recently committed card message for each requested run in this conversation. */
    public Map<String, String> replies(Scope scope, Collection<String> runIds) {
        if (runIds == null || runIds.isEmpty()) return Map.of();
        var ids = runIds.stream().filter(id -> id != null && !id.isBlank()).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        var replies = new LinkedHashMap<String, String>();
        new NamedParameterJdbcTemplate(jdbc).query("""
                SELECT reply_run_id,reply_body FROM (
                    SELECT reply_run_id,reply_body,
                           ROW_NUMBER() OVER (PARTITION BY reply_run_id ORDER BY reply_order DESC) AS rn
                    FROM chat_artifact_ref
                    WHERE tenant_id=:tenant AND owner_id=:owner AND app_id=:app AND conversation_id=:conversation
                      AND reply_run_id IN (:ids)
                ) latest WHERE rn=1
                """, Map.of("tenant", scope.tenant(), "owner", scope.owner(), "app", scope.appKey(),
                "conversation", scope.conversationId(), "ids", ids), rs -> {
            replies.put(rs.getString("reply_run_id"), rs.getString("reply_body"));
        });
        return replies;
    }

    /** Hard deletion invalidates every reference to the conversation, including replies from other participants. */
    public void forgetConversation(String tenant, String appId, String conversationId) {
        require(tenant, 128);
        require(appId, 256);
        require(conversationId, 256);
        jdbc.update("DELETE FROM chat_artifact_ref WHERE tenant_id=? AND app_id=? AND conversation_id=?",
                tenant, appId, conversationId);
    }

    public String readText(Scope scope, String refId, int maxBytes) {
        Ref ref = resolve(scope, refId);
        if (ref.byteSize() > maxBytes) throw new IllegalArgumentException("文件超过本次读取上限。");
        try (var input = artifacts.open(scope.tenant(), scope.owner(), ref.artifactId(), 0, ref.byteSize())) {
            byte[] bytes = input.readNBytes((int) ref.byteSize());
            if (bytes.length != ref.byteSize()) throw new IllegalStateException("读取的文件内容不完整。");
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw new IllegalArgumentException("该文件不是 UTF-8 文本。", invalid);
        } catch (IOException failure) {
            throw new IllegalStateException("读取文件失败。", failure);
        }
    }

    private static String fingerprint(byte[] content, String... metadata) {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            for (String field : metadata) {
                byte[] value = field == null ? new byte[0] : field.getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(4).putInt(value.length).array());
                hash.update(value);
            }
            return HexFormat.of().formatHex(hash.digest(content));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static void require(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max)
            throw new IllegalArgumentException("Invalid chat artifact metadata");
    }

    private static IllegalArgumentException missing() {
        return new IllegalArgumentException("聊天文件不存在或无权限。");
    }
}
