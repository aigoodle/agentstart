package io.aigoodle.artifact;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** One row per output file; the row is also the durable transfer queue. */
public class ArtifactService {
    private static final String METADATA =
            "id,conversation_id,execution_id,run_id,node_id,source,title,filename,kind,mime_type,byte_size,status,attempts,created_at,error_code";
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ArtifactService.class);
    private final JdbcTemplate jdbc;
    private final ArtifactObjectStore objects;
    private final ArtifactDownloader downloader;

    public ArtifactService(JdbcTemplate jdbc, ArtifactObjectStore objects, ArtifactDownloader downloader) {
        this.jdbc = jdbc;
        this.objects = objects;
        this.downloader = downloader;
    }

    private ArtifactApplicationResolver applications = (tenant, appId) -> null;

    public void configureApplications(ArtifactApplicationResolver applications) {
        this.applications = applications;
    }

    private String applicationCode(String tenant, String appId) {
        String code = blank(appId) ? null : applications.resolveCode(tenant, appId);
        if (blank(code)) return "unassigned";
        if (!code.matches("[a-zA-Z0-9_-]{1,100}"))
            throw new IllegalArgumentException("Invalid application code for artifact storage");
        return code;
    }

    public record LocalOrigin(String appId, String executionId, String runId, String nodeId) {}

    /** 小型二进制成果复用文件归档流程。临时路径只由服务端生成。 */
    public ArtifactFile storeBytes(
            String tenant, String owner, String conversation, String source, String title,
            String filename, String mime, byte[] data, LocalOrigin origin) {
        if (data.length == 0 || data.length > downloader.maxBytes()) {
            throw new IllegalArgumentException("文件为空或超过了成果存储大小限制");
        }
        Path tmp = null;
        try {
            tmp = Files.createTempFile("agentstart-artifact-", ".tmp");
            Files.write(tmp, data);
            return storeLocalFile(tenant, owner, conversation, source, title, filename, mime, tmp, origin);
        } catch (java.io.IOException failed) {
            throw new IllegalStateException("无法暂存成果文件", failed);
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (java.io.IOException ignored) {
                    LOG.warn("成果临时文件清理失败");
                }
            }
        }
    }

    /** Archive a trusted server-created file synchronously. The caller owns and removes the local file. */
    public ArtifactFile storeLocalFile(
            String tenant,
            String owner,
            String conversation,
            String source,
            String title,
            String filename,
            String mime,
            Path file) {
        return storeLocalFile(tenant, owner, conversation, source, title, filename, mime, file,
                new LocalOrigin(null, null, null, null));
    }

    public ArtifactFile storeLocalFile(
            String tenant,
            String owner,
            String conversation,
            String source,
            String title,
            String filename,
            String mime,
            Path file,
            LocalOrigin origin) {
        required(tenant);
        required(owner);
        required(source);
        required(filename);
        required(mime);
        if (tenant.length() > 128
                || owner.length() > 128
                || source.length() > 128
                || (conversation != null && conversation.length() > 256)
                || (origin.executionId() != null && origin.executionId().length() > 256)
                || (origin.runId() != null && origin.runId().length() > 256)
                || (origin.nodeId() != null && origin.nodeId().length() > 128)
                || (title != null && title.length() > 512)
                || filename.length() > 512
                || mime.length() > 128
                || !mime.matches("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+"))
            throw new IllegalArgumentException("Invalid artifact metadata");
        filename = filename.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_");
        String id = com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
        long now = System.currentTimeMillis();
        String appCode = applicationCode(tenant, origin.appId());
        String key = objectKey(appCode, now, mime, filename);
        ArtifactObjectStore.Stored stored;
        try {
            if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || Files.size(file) == 0
                    || Files.size(file) > downloader.maxBytes())
                throw new IllegalArgumentException("文件为空或超过了成果存储大小限制。");
            stored = objects.put(key, mime, file);
        } catch (IllegalArgumentException invalid) {
            throw invalid;
        } catch (Exception error) {
            throw new IllegalStateException("Cannot archive local artifact", error);
        }
        jdbc.update(
                """
                INSERT INTO generated_artifact
                 (id,dedup_key,tenant_id,owner_id,conversation_id,execution_id,run_id,node_id,source,title,filename,kind,mime_type,
                  source_url,app_code,object_key,status,next_attempt,created_at,updated_at,
                  storage_provider,object_url,bucket,byte_size)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'',?,?,'READY',?,?,?,?,?,?,?)
                """,
                id,
                hash("local:" + id),
                tenant,
                owner,
                blank(conversation) ? id : conversation,
                blank(origin.executionId()) ? id : origin.executionId(),
                origin.runId(),
                origin.nodeId(),
                source,
                title == null ? filename : title,
                filename,
                kind(mime, filename),
                mime,
                appCode,
                stored.key(),
                now,
                now,
                now,
                stored.provider(),
                stored.url(),
                stored.bucket(),
                stored.size());
        return file(tenant, owner, id);
    }

    public Artifact register(
            String tenant,
            String owner,
            String conversation,
            String execution,
            String run,
            String node,
            String source,
            String slot,
            String title,
            String filename,
            String mime,
            String url) {
        return register(
                tenant, owner, conversation, execution, run, node, source, slot, title, filename, mime, url, null);
    }

    public Artifact register(
            String tenant,
            String owner,
            String conversation,
            String execution,
            String run,
            String node,
            String source,
            String slot,
            String title,
            String filename,
            String mime,
            String url,
            String appId) {
        required(tenant);
        required(owner);
        required(execution);
        required(source);
        required(slot);
        required(url);
        if (url.length() > 40_000_000) throw new IllegalArgumentException("Artifact source too large");
        filename = filename == null ? "output.bin" : filename.replaceAll("[\\\\/:*?\"<>|\r\n]", "_");
        if (tenant.length() > 128
                || owner.length() > 128
                || source.length() > 128
                || slot.length() > 256
                || (run != null && run.length() > 256)
                || (node != null && node.length() > 128)
                || (mime != null && mime.length() > 128)
                || filename.length() > 512
                || execution.length() > 256
                || (conversation != null && conversation.length() > 256))
            throw new IllegalArgumentException("Artifact metadata too long");
        mime = (mime == null ? "application/octet-stream" : mime)
                .split(";", 2)[0]
                .trim()
                .toLowerCase(java.util.Locale.ROOT);
        if (!mime.matches("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+"))
            throw new IllegalArgumentException("Invalid artifact MIME type");
        String kind = kind(mime, filename);
        String dedupKey = hash(tenant + "\n" + owner + "\n" + execution + "\n" + slot);
        var existing = jdbc.queryForList(
                "SELECT id FROM generated_artifact WHERE dedup_key=? AND tenant_id=? AND owner_id=?",
                String.class,
                dedupKey,
                tenant,
                owner);
        if (!existing.isEmpty()) return get(tenant, owner, existing.getFirst());
        String id = com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr();
        long now = System.currentTimeMillis();
        String appCode = applicationCode(tenant, appId);
        String objectKey = objectKey(appCode, now, mime, filename);
        try {
            insertUnique(
                    "INSERT INTO generated_artifact(id,dedup_key,tenant_id,owner_id,conversation_id,execution_id,run_id,node_id,source,title,filename,kind,mime_type,source_url,app_code,object_key,status,next_attempt,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?,?,?)",
                    id,
                    dedupKey,
                    tenant,
                    owner,
                    blank(conversation) ? (blank(run) ? execution : run) : conversation,
                    execution,
                    run,
                    node,
                    source,
                    title == null ? filename : title.substring(0, Math.min(512, title.length())),
                    filename,
                    kind,
                    mime,
                    url,
                    appCode,
                    objectKey,
                    now,
                    now,
                    now);
        } catch (DuplicateKeyException duplicate) {
            // Concurrent retries reuse the first registration, never a second snowflake record.
            var winner = jdbc.queryForList(
                    "SELECT id FROM generated_artifact WHERE dedup_key=? AND tenant_id=? AND owner_id=?",
                    String.class,
                    dedupKey,
                    tenant,
                    owner);
            if (winner.isEmpty()) throw duplicate;
            return get(tenant, owner, winner.getFirst());
        }
        return get(tenant, owner, id);
    }

    private ArtifactAccess access = new ArtifactAccess("");
    private String apiBase = "/agent-start";

    public void configureAccess(ArtifactAccess access, String apiBase) {
        this.access = access;
        this.apiBase = apiBase == null || apiBase.equals("/") ? "" : apiBase.replaceAll("/+$", "");
    }

    public ArtifactFile file(String tenant, String owner, String id) {
        var a = get(tenant, owner, id);
        if (!"READY".equals(a.status())) throw new IllegalStateException("Artifact is not stored yet");
        String path = contentPath(id);
        String storedUrl =
                jdbc.queryForObject("SELECT object_url FROM generated_artifact WHERE id=?", String.class, id);
        String url = blank(storedUrl) ? path : storedUrl;
        return new ArtifactFile(
                id,
                a.filename(),
                a.kind(),
                a.mimeType(),
                a.byteSize(),
                a.status(),
                url,
                url,
                blank(storedUrl) ? path + "?download=true" : url);
    }

    public String accessUrl(String tenant, String owner, String id, boolean download) {
        var a = get(tenant, owner, id);
        if (!"READY".equals(a.status())) throw new IllegalStateException("Artifact is not stored yet");
        if (!download && !Set.of("image", "video", "audio", "pdf").contains(a.kind())) download = true;
        var row = jdbc.queryForMap("SELECT storage_provider,bucket,object_key FROM generated_artifact WHERE id=?", id);
        try {
            String publicUrl = objects.publicUrl(
                    (String) row.get("storage_provider"),
                    (String) row.get("bucket"),
                    (String) row.get("object_key"),
                    a.mimeType());
            if (publicUrl != null && !download) return publicUrl;
            String direct = objects.browserUrl(
                    (String) row.get("storage_provider"),
                    (String) row.get("bucket"),
                    (String) row.get("object_key"),
                    a.filename(),
                    download);
            if (direct != null) return direct;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot open artifact", e);
        }
        return contentPath(id) + "?ticket=" + access.issue(tenant, owner, id, download);
    }

    private String contentPath(String id) {
        return apiBase + "/artifacts/" + id + "/content";
    }

    /** Resolve only this owner's stored object URL; a matching path on an unrelated host is never trusted. */
    public String resolveId(String tenant, String owner, String value) {
        if (value == null) return null;
        String relativeId = referenceId(value);
        if (relativeId != null) {
            get(tenant, owner, relativeId);
            return relativeId;
        }
        if (value.length() > 8192) return null;
        try {
            var uri = java.net.URI.create(value);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null
                    || uri.getUserInfo() != null) return null;
            // Refresh signed links by the exact persisted origin and object path, never by an ID in a foreign URL.
            String location = value.split("[?#]", 2)[0];
            return jdbc
                    .query(
                            "SELECT id FROM generated_artifact WHERE tenant_id=? AND owner_id=? AND object_url=? AND status='READY'",
                            (rs, n) -> rs.getString("id"),
                            tenant,
                            owner,
                            location)
                    .stream()
                    .findFirst()
                    .orElse(null);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public ArtifactAccess.Grant grant(String id, String ticket) {
        return access.verify(id, ticket);
    }

    public java.io.InputStream open(String tenant, String owner, String id, long offset, long length) {
        var a = get(tenant, owner, id);
        if (!"READY".equals(a.status())) throw new IllegalStateException("Artifact is not stored yet");
        if (offset < 0 || length < 1 || offset + length > a.byteSize())
            throw new IllegalArgumentException("Invalid artifact range");
        var row = jdbc.queryForMap("SELECT storage_provider,bucket,object_key FROM generated_artifact WHERE id=?", id);
        try {
            return objects.open(
                    (String) row.get("storage_provider"),
                    (String) row.get("bucket"),
                    (String) row.get("object_key"),
                    offset,
                    length);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot stream artifact", e);
        }
    }
    /** Resolve a durable reference only at a trusted model boundary; this URL is never persisted as node output. */
    public String providerUrl(String tenant, String owner, String id) {
        return url(tenant, owner, id, false);
    }

    public static String referenceId(String value) {
        if (value == null) return null;
        // Only application-relative canonical references are accepted; never trust a foreign host with a matching path.
        var match = java.util.regex.Pattern.compile(
                        "^(?:/chatapi)?(?:/[^?#]+)?/artifacts/((?:[1-9][0-9]{0,18}|[a-f0-9]{64}))/content(?:\\?download=true)?$")
                .matcher(value);
        return match.matches() ? match.group(1) : null;
    }

    public Object resolveProviderReferences(String tenant, String owner, Object value) {
        if (value instanceof String text) {
            String id = resolveId(tenant, owner, text);
            return id == null ? text : providerUrl(tenant, owner, id);
        }
        if (value instanceof List<?> list)
            return list.stream()
                    .map(v -> resolveProviderReferences(tenant, owner, v))
                    .toList();
        if (value instanceof Map<?, ?> map) {
            if (map.get("artifactId") instanceof String id) return providerUrl(tenant, owner, id);
            var result = new LinkedHashMap<String, Object>();
            map.forEach((k, v) -> result.put(k.toString(), resolveProviderReferences(tenant, owner, v)));
            return result;
        }
        return value;
    }

    public boolean hasGenerationReceipt(String tenant, String owner, String execution, String source) {
        if (owner == null || owner.isBlank()) return false;
        return !jdbc.queryForList(
                        "SELECT id FROM artifact_generation WHERE tenant_id=? AND owner_id=? AND execution_id=? AND source=?",
                        tenant,
                        owner,
                        execution,
                        source)
                .isEmpty();
    }

    public String generation(String tenant, String owner, String execution, String source, String requestHash) {
        var rows = jdbc.queryForList(
                "SELECT request_hash,output_json FROM artifact_generation WHERE dedup_key=? AND tenant_id=? AND owner_id=?",
                generationKey(tenant, owner, execution, source),
                tenant,
                owner);
        if (rows.isEmpty()) return null;
        if (!requestHash.equals(rows.getFirst().get("request_hash")))
            throw new IllegalArgumentException("Execution ID reused with different generation inputs");
        return (String) rows.getFirst().get("output_json");
    }

    public void rememberGeneration(
            String tenant, String owner, String execution, String source, String requestHash, String output) {
        required(tenant);
        required(owner);
        required(execution);
        try {
            insertUnique(
                    "INSERT INTO artifact_generation(id,dedup_key,tenant_id,owner_id,execution_id,source,request_hash,output_json,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                    com.baomidou.mybatisplus.core.toolkit.IdWorker.getIdStr(),
                    generationKey(tenant, owner, execution, source),
                    tenant,
                    owner,
                    execution,
                    source,
                    requestHash,
                    output,
                    System.currentTimeMillis());
        } catch (DuplicateKeyException duplicate) {
            generation(tenant, owner, execution, source, requestHash);
        }
    }

    public void finishGeneration(String tenant, String owner, String execution, String source, String output) {
        jdbc.update(
                "UPDATE artifact_generation SET output_json=? WHERE dedup_key=? AND tenant_id=? AND owner_id=?",
                output,
                generationKey(tenant, owner, execution, source),
                tenant,
                owner);
    }

    /** A duplicate must not abort the caller's PostgreSQL generation-receipt transaction. */
    private int insertUnique(String sql, Object... arguments) {
        return jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Integer>) connection -> {
            var savepoint = connection.getAutoCommit() ? null : connection.setSavepoint();
            try (var statement = connection.prepareStatement(sql)) {
                for (int index = 0; index < arguments.length; index++) statement.setObject(index + 1, arguments[index]);
                return statement.executeUpdate();
            } catch (java.sql.SQLException failure) {
                if (savepoint != null) connection.rollback(savepoint);
                throw failure;
            } finally {
                if (savepoint != null) connection.releaseSavepoint(savepoint);
            }
        });
    }

    private static String generationKey(String tenant, String owner, String execution, String source) {
        return hash(tenant + "\n" + owner + "\n" + execution + "\n" + source);
    }

    public List<Artifact> list(String tenant, String owner, int limit, int offset) {
        required(tenant);
        required(owner);
        return jdbc.query(
                "SELECT " + METADATA
                        + " FROM generated_artifact WHERE tenant_id=? AND owner_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?",
                (rs, n) -> map(rs),
                tenant,
                owner,
                Math.max(1, Math.min(limit, 200)),
                Math.max(0, offset));
    }

    public Artifact get(String tenant, String owner, String id) {
        return jdbc
                .query(
                        "SELECT " + METADATA + " FROM generated_artifact WHERE tenant_id=? AND owner_id=? AND id=?",
                        (rs, n) -> map(rs),
                        tenant,
                        owner,
                        id)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Artifact not found"));
    }

    /** A chat reply may only bind an existing output from the same application and conversation. */
    Artifact conversationOutput(String tenant, String owner, String appId, String conversation, String id) {
        return jdbc.query(
                        "SELECT " + METADATA + " FROM generated_artifact WHERE tenant_id=? AND owner_id=?"
                                + " AND app_code=? AND conversation_id=? AND id=? AND status='READY'",
                        (rs, row) -> map(rs), tenant, owner, applicationCode(tenant, appId), conversation, id)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Artifact not found"));
    }

    public void retry(String tenant, String owner, String id) {
        get(tenant, owner, id);
        jdbc.update(
                "UPDATE generated_artifact SET status='PENDING',attempts=0,error_code=NULL,next_attempt=? WHERE tenant_id=? AND owner_id=? AND id=? AND status='FAILED'",
                System.currentTimeMillis(),
                tenant,
                owner,
                id);
    }

    public String url(String tenant, String owner, String id, boolean download) {
        var a = get(tenant, owner, id);
        if (!a.status().equals("READY")) throw new IllegalStateException("Artifact is not ready");
        if (!download && !Set.of("image", "video", "audio", "pdf").contains(a.kind())) download = true;
        var row = jdbc.queryForMap("SELECT storage_provider,bucket,object_key FROM generated_artifact WHERE id=?", id);
        try {
            String publicUrl = objects.publicUrl(
                    (String) row.get("storage_provider"),
                    (String) row.get("bucket"),
                    (String) row.get("object_key"),
                    a.mimeType());
            if (publicUrl != null && !download) return publicUrl;
            return objects.signedUrl(
                    (String) row.get("storage_provider"),
                    (String) row.get("bucket"),
                    (String) row.get("object_key"),
                    a.filename(),
                    download);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot open artifact");
        }
    }

    public void transferDue() {
        long now = System.currentTimeMillis();
        var rows = jdbc.queryForList(
                "SELECT id FROM generated_artifact WHERE (status='PENDING' OR status='TRANSFERRING') AND next_attempt<=? ORDER BY created_at LIMIT 5",
                now);
        for (var row : rows) transfer((String) row.get("id"), System.currentTimeMillis());
    }

    private static String objectKey(String appCode, long createdAt, String mime, String filename) {
        String extension =
                switch (mime) {
                    case "image/png" -> "png";
                    case "image/jpeg" -> "jpg";
                    case "image/webp" -> "webp";
                    case "image/gif" -> "gif";
                    case "image/avif" -> "avif";
                    case "image/svg+xml" -> "svg";
                    case "video/mp4" -> "mp4";
                    case "video/webm" -> "webm";
                    case "video/quicktime" -> "mov";
                    case "audio/mpeg" -> "mp3";
                    case "audio/wav", "audio/x-wav" -> "wav";
                    case "audio/ogg" -> "ogg";
                    case "application/pdf" -> "pdf";
                    default -> {
                        var match = java.util.regex.Pattern.compile("\\.([a-zA-Z0-9]{1,12})$")
                                .matcher(filename);
                        yield match.find() ? match.group(1).toLowerCase(Locale.ROOT) : "bin";
                    }
                };
        var date = java.time.Instant.ofEpochMilli(createdAt)
                .atZone(java.time.ZoneId.of("Asia/Shanghai"))
                .toLocalDate();
        return "artifacts/" + appCode + "/" + date + "/" + UUID.randomUUID() + "." + extension;
    }

    private void transfer(String id, long now) {
        long lease = now + 900_000;
        if (jdbc.update(
                        "UPDATE generated_artifact SET status='TRANSFERRING',next_attempt=?,updated_at=? WHERE id=? AND (status='PENDING' OR status='TRANSFERRING') AND next_attempt<=?",
                        lease,
                        now,
                        id,
                        now)
                != 1) return;
        var row = jdbc.queryForMap("SELECT * FROM generated_artifact WHERE id=?", id);
        java.nio.file.Path file = null;
        try {
            file = downloader.fetch((String) row.get("source_url"));
            String key = (String) row.get("object_key");
            if (blank(key)) {
                // Legacy pending rows also receive a durable key before the first upload.
                key = objectKey(
                        Objects.toString(row.get("app_code"), "unassigned"),
                        ((Number) row.get("created_at")).longValue(),
                        (String) row.get("mime_type"),
                        (String) row.get("filename"));
                jdbc.update("UPDATE generated_artifact SET object_key=? WHERE id=? AND object_key IS NULL", key, id);
                key = jdbc.queryForObject("SELECT object_key FROM generated_artifact WHERE id=?", String.class, id);
            }
            var stored = objects.put(key, (String) row.get("mime_type"), file);
            jdbc.update(
                    "UPDATE generated_artifact SET status='READY',storage_provider=?,object_url=?,bucket=?,object_key=?,byte_size=?,source_url='',error_code=NULL,updated_at=? WHERE id=? AND status='TRANSFERRING' AND next_attempt=?",
                    stored.provider(),
                    stored.url(),
                    stored.bucket(),
                    stored.key(),
                    stored.size(),
                    System.currentTimeMillis(),
                    id,
                    lease);
        } catch (Exception failure) {
            int attempts = ((Number) row.get("attempts")).intValue() + 1;
            LOG.warn(
                    "Artifact transfer failed: id={}, attempt={}, causeType={}",
                    id,
                    attempts,
                    failure.getClass().getSimpleName());
            jdbc.update(
                    "UPDATE generated_artifact SET status=?,attempts=?,error_code='artifact_transfer_failed',next_attempt=?,updated_at=? WHERE id=? AND status='TRANSFERRING' AND next_attempt=?",
                    attempts >= 5 ? "FAILED" : "PENDING",
                    attempts,
                    System.currentTimeMillis() + Math.min(600_000, 30_000L * (1L << attempts)),
                    System.currentTimeMillis(),
                    id,
                    lease);
        } finally {
            if (file != null)
                try {
                    Files.deleteIfExists(file);
                } catch (Exception ignored) {
                }
        }
    }

    private static Artifact map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Artifact(
                rs.getString("id"),
                rs.getString("conversation_id"),
                rs.getString("execution_id"),
                rs.getString("run_id"),
                rs.getString("node_id"),
                rs.getString("source"),
                rs.getString("title"),
                rs.getString("filename"),
                rs.getString("kind"),
                rs.getString("mime_type"),
                rs.getLong("byte_size"),
                rs.getString("status"),
                rs.getInt("attempts"),
                rs.getLong("created_at"),
                rs.getString("error_code"));
    }

    public static String kind(String mime, String filename) {
        if (mime.startsWith("image/") && !mime.equals("image/svg+xml")) return "image";
        if (mime.startsWith("video/")) return "video";
        if (mime.startsWith("audio/")) return "audio";
        if (mime.equals("application/pdf")) return "pdf";
        if (filename.matches("(?i).*\\.(xlsx?|csv|ods)$")) return "spreadsheet";
        if (filename.matches("(?i).*\\.(docx?|txt|md|pptx?)$")) return "document";
        return "file";
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static void required(String s) {
        if (blank(s)) throw new IllegalArgumentException("Artifact identity and source are required");
    }

    private static String hash(String s) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
