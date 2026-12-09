package io.aigoodle.artifact;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
        String id = hash(tenant + "\n" + owner + "\n" + execution + "\n" + slot);
        long now = System.currentTimeMillis();
        try {
            jdbc.update(
                    "INSERT INTO generated_artifact(id,tenant_id,owner_id,conversation_id,execution_id,run_id,node_id,source,title,filename,kind,mime_type,source_url,status,next_attempt,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?,?,?)",
                    id,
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
                    now,
                    now,
                    now);
        } catch (DuplicateKeyException duplicate) {
            /* stable invocation + output slot: first successful output wins */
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
        String path = apiBase + "/artifacts/" + id + "/content";
        return new ArtifactFile(
                id,
                a.filename(),
                a.kind(),
                a.mimeType(),
                a.byteSize(),
                a.status(),
                path,
                path,
                path + "?download=true");
    }

    public String accessUrl(String tenant, String owner, String id, boolean download) {
        get(tenant, owner, id);
        return file(tenant, owner, id).url() + "?ticket=" + access.issue(tenant, owner, id, download);
    }

    public ArtifactAccess.Grant grant(String id, String ticket) {
        return access.verify(id, ticket);
    }

    public java.io.InputStream open(String tenant, String owner, String id, long offset, long length) {
        var a = get(tenant, owner, id);
        if (!"READY".equals(a.status())) throw new IllegalStateException("Artifact is not stored yet");
        if (offset < 0 || length < 1 || offset + length > a.byteSize())
            throw new IllegalArgumentException("Invalid artifact range");
        var row = jdbc.queryForMap("SELECT bucket,object_key FROM generated_artifact WHERE id=?", id);
        try {
            return objects.open((String) row.get("bucket"), (String) row.get("object_key"), offset, length);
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
                        "^(?:/chatapi)?(?:/[^?#]+)?/artifacts/([a-f0-9]{64})/content(?:\\?download=true)?$")
                .matcher(value);
        return match.matches() ? match.group(1) : null;
    }

    public Object resolveProviderReferences(String tenant, String owner, Object value) {
        if (value instanceof String text) {
            String id = referenceId(text);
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
                "SELECT request_hash,output_json FROM artifact_generation WHERE id=? AND tenant_id=? AND owner_id=?",
                generationId(tenant, owner, execution, source),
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
            jdbc.update(
                    "INSERT INTO artifact_generation(id,tenant_id,owner_id,execution_id,source,request_hash,output_json,created_at) VALUES(?,?,?,?,?,?,?,?)",
                    generationId(tenant, owner, execution, source),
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
                "UPDATE artifact_generation SET output_json=? WHERE id=? AND tenant_id=? AND owner_id=?",
                output,
                generationId(tenant, owner, execution, source),
                tenant,
                owner);
    }

    private static String generationId(String tenant, String owner, String execution, String source) {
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
        var row = jdbc.queryForMap("SELECT bucket,object_key FROM generated_artifact WHERE id=?", id);
        try {
            return objects.signedUrl(
                    (String) row.get("bucket"), (String) row.get("object_key"), a.filename(), download);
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
            var stored = objects.put("artifacts/" + id.substring(0, 2) + "/" + id, (String) row.get("mime_type"), file);
            jdbc.update(
                    "UPDATE generated_artifact SET status='READY',bucket=?,object_key=?,byte_size=?,source_url='',error_code=NULL,updated_at=? WHERE id=? AND status='TRANSFERRING' AND next_attempt=?",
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
