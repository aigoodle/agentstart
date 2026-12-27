package io.aigoodle.plugin.codex;

import io.aigoodle.artifact.Artifact;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.common.context.CurrentUser;
import io.aigoodle.common.context.PrincipalType;
import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.plugin.codex.CodexJobs.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;
import org.springframework.jdbc.core.JdbcTemplate;

/** All reads are owner-scoped. Never resolve an input URL supplied by a worker or a model. */
final class ArtifactCodexFiles implements CodexFiles {
    private static final String SOURCE = "codex";
    private static final Pattern UNSAFE = Pattern.compile("[/\\\\:*?\"<>|\\p{Cntrl}]");
    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("txt", "text/plain"),
            Map.entry("md", "text/markdown"),
            Map.entry("csv", "text/csv"),
            Map.entry("patch", "text/plain"),
            Map.entry("diff", "text/plain"),
            Map.entry("json", "application/json"),
            Map.entry("pdf", "application/pdf"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("png", "image/png"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"));
    private final JdbcTemplate jdbc;
    private final ArtifactService artifacts;
    private final int maxBytes;

    ArtifactCodexFiles(JdbcTemplate jdbc, ArtifactService artifacts, int maxBytes) {
        this.jdbc = jdbc;
        this.artifacts = artifacts;
        this.maxBytes = maxBytes;
    }

    private Artifact available(Caller caller, String id) {
        Artifact item;
        try {
            item = artifacts.get(caller.tenant(), caller.owner(), id);
        } catch (IllegalArgumentException missing) {
            throw new Problem(404, "file_not_found", "成果不可用");
        }
        if (!"READY".equals(item.status())) throw new Problem(409, "file_not_ready", "成果尚未就绪");
        checkSize(item.byteSize());
        return item;
    }

    @Override
    public void checkInput(Caller caller, String id) {
        available(caller, id);
    }

    @Override
    public Binary read(Caller caller, String id) {
        var item = available(caller, id);
        try (var input = artifacts.open(caller.tenant(), caller.owner(), id, 0, item.byteSize())) {
            var bytes = input.readNBytes(Math.toIntExact(item.byteSize()) + 1);
            if (bytes.length != item.byteSize()) throw new IOException("Incomplete artifact");
            return new Binary(item.filename(), item.mimeType(), bytes);
        } catch (IOException | IllegalStateException unavailable) {
            throw new Problem(503, "file_unavailable", "成果存储读取失败");
        }
    }

    private void checkSize(long size) {
        if (size < 1 || size > maxBytes) throw new Problem(413, "file_size", "文件为空或超过限制");
    }

    @Override
    public void checkSlot(String slot) {
        if (slot == null
                || slot.isBlank()
                || slot.length() > 180
                || slot.getBytes(StandardCharsets.UTF_8).length > 255
                || !slot.strip().equals(slot)
                || slot.startsWith(".")
                || slot.endsWith(".")
                || UNSAFE.matcher(slot).find()
                || !TYPES.containsKey(extension(slot))) {
            throw new Problem(400, "invalid_slot", "输出文件名或格式不受支持");
        }
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    @Override
    public String stage(
            Caller caller, String jobId, String attemptId, Origin origin, String slot, String sha256, byte[] bytes) {
        checkSlot(slot);
        checkSize(bytes.length);
        String ext = extension(slot);
        if (!matchesType(ext, bytes)) throw new Problem(400, "file_type", "文件内容与格式不匹配");
        var location = origin == null
                ? new ArtifactService.LocalOrigin(null, jobId, null, null)
                : new ArtifactService.LocalOrigin(
                        origin.appId(), origin.executionId(), origin.runId(), origin.nodeId());
        // The upload HTTP identity is a device. Resolve the originating app as the trusted owner.
        var owner = CurrentUser.builder()
                .tenantId(caller.tenant())
                .userId(caller.owner())
                .principalType(PrincipalType.USER)
                .build();
        var file = UserContextHolder.callAs(
                owner,
                () -> artifacts.storeBytes(
                        caller.tenant(),
                        stagingOwner(jobId, attemptId),
                        origin == null ? jobId : origin.conversationId(),
                        SOURCE,
                        slot,
                        slot,
                        TYPES.get(ext),
                        bytes,
                        location));
        if (file.byteSize() != bytes.length) throw new Problem(503, "storage_incomplete", "成果存储不完整");
        return file.artifactId();
    }

    private static String stagingOwner(String jobId, String attemptId) {
        return "codex-staging:" + CodexAccess.hash(jobId + "/" + attemptId);
    }

    @Override
    public void publish(Caller caller, String jobId, String attemptId, Upload upload) {
        int rows = jdbc.update(
                """
                UPDATE generated_artifact SET owner_id=?,updated_at=?
                WHERE id=? AND tenant_id=? AND owner_id=? AND status='READY' AND filename=? AND source=?
                """,
                caller.owner(),
                System.currentTimeMillis(),
                upload.artifactId(),
                caller.tenant(),
                stagingOwner(jobId, attemptId),
                upload.slot(),
                SOURCE);
        if (rows != 1) throw new Problem(409, "invalid_delivery", "成果未就绪或不属于本轮任务");
    }

    private static boolean matchesType(String ext, byte[] bytes) {
        try {
            return switch (ext) {
                case "pdf" -> starts(bytes, "%PDF-".getBytes(StandardCharsets.US_ASCII));
                case "png" -> starts(bytes, new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10});
                case "jpg", "jpeg" -> starts(bytes, new byte[] {-1, -40, -1});
                case "docx" -> office(bytes, "word/document.xml");
                case "xlsx" -> office(bytes, "xl/workbook.xml");
                case "pptx" -> office(bytes, "ppt/presentation.xml");
                default -> {
                    String text = StandardCharsets.UTF_8
                            .newDecoder()
                            .decode(ByteBuffer.wrap(bytes))
                            .toString();
                    if (text.indexOf(0) >= 0 || text.isBlank()) yield false;
                    if (ext.equals("json"))
                        JsonUtils.mapper()
                                .reader()
                                .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                                .readTree(text);
                    yield true;
                }
            };
        } catch (IOException | IllegalArgumentException invalid) {
            return false;
        }
    }

    private static boolean starts(byte[] data, byte[] magic) {
        return data.length >= magic.length && Arrays.equals(data, 0, magic.length, magic, 0, magic.length);
    }

    // Identify the package using entry names only. Never extract paths or trust declared uncompressed sizes.
    private static boolean office(byte[] data, String document) throws IOException {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            boolean manifest = false, main = false;
            int count = 0, remaining = 64 * 1024 * 1024;
            byte[] buffer = new byte[8192];
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++count > 4096) return false;
                String name = entry.getName();
                if (name.endsWith("vbaProject.bin")) return false;
                manifest |= name.equals("[Content_Types].xml");
                main |= name.equals(document);
                for (int n; (n = zip.read(buffer)) != -1; ) {
                    remaining -= n;
                    if (remaining < 0) return false;
                }
            }
            return manifest && main;
        }
    }
}
