package io.aigoodle.workflow.node.builtin;

import io.aigoodle.ai.chat.ChatMessage;
import io.aigoodle.ai.content.ContentBlock;
import io.aigoodle.ai.content.ImageInputBlock;
import io.aigoodle.artifact.Artifact;
import io.aigoodle.artifact.ArtifactService;
import io.aigoodle.workflow.node.ExecutionContext;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Attaches only explicitly selected caller-owned artifacts to the current user prompt. */
final class LlmVisionInputs {
    private static final Pattern ID = Pattern.compile("(?:[1-9][0-9]{0,18}|[a-f0-9]{64})");
    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final int MIB = 1024 * 1024;

    private LlmVisionInputs() {}

    static List<ChatMessage> attach(
            Object selector, ExecutionContext context, List<ChatMessage> messages, ArtifactService artifacts) {
        if (!(selector instanceof List<?> path)
                || path.size() != 2
                || !(path.get(0) instanceof String node)
                || node.isBlank()
                || !(path.get(1) instanceof String field)
                || field.isBlank()) throw new IllegalArgumentException("视觉输入需要指定上游节点与图片成果 ID 字段。");
        Object raw = context.getPool().get(node + "." + field);
        if (raw == null || raw instanceof String text && text.isBlank()) return messages;
        if (!(raw instanceof String value)) throw new IllegalArgumentException("视觉输入必须是英文逗号分隔的图片成果 ID。");
        String[] ids = value.split(",", 7);
        if (ids.length > 6) throw new IllegalArgumentException("视觉输入单次最多支持 6 张图片。");
        for (String id : ids) {
            if (!ID.matcher(id.strip()).matches())
                throw new IllegalArgumentException("视觉输入只能使用有效的图片成果 ID，不能填写网址或图片数据。");
        }
        if (artifacts == null) throw new IllegalArgumentException("未配置图片成果存储服务，无法读取视觉输入。");
        String tenant = context.getTenantId(), owner = context.getUserId();
        if (tenant == null || tenant.isBlank() || owner == null || owner.isBlank())
            throw new IllegalArgumentException("缺少当前执行用户身份，无法读取参考图片。");

        ChatMessage prompt = messages.getLast();
        List<ContentBlock> content = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < ids.length; i++) {
            context.throwIfCancelled();
            String id = ids[i].strip();
            String label = "第 " + (i + 1) + " 张参考图片";
            Artifact file;
            try {
                file = artifacts.get(tenant, owner, id);
            } catch (RuntimeException denied) {
                throw new IllegalArgumentException(label + "不存在或无权访问，请重新选择。");
            }
            if (!"READY".equals(file.status())) throw new IllegalArgumentException(label + "尚未存储完成。");
            if (!"image".equals(file.kind()) || file.mimeType() == null || !TYPES.contains(file.mimeType()))
                throw new IllegalArgumentException(label + "需要 JPEG、PNG 或 WebP 格式。");
            if (file.byteSize() < 1 || file.byteSize() > 5 * MIB)
                throw new IllegalArgumentException(label + "为空或超过 5 MiB。");
            total += file.byteSize();
            if (total > 10 * MIB) throw new IllegalArgumentException("参考图片总大小不能超过 10 MiB。");
            byte[] bytes;
            try (var stream = artifacts.open(tenant, owner, id, 0, file.byteSize())) {
                bytes = stream.readNBytes((int) file.byteSize());
                if (bytes.length != file.byteSize()) throw new IOException();
            } catch (IOException | RuntimeException unavailable) {
                throw new IllegalArgumentException(label + "读取失败，请检查素材是否可用。");
            }
            if (!matchesMime(file.mimeType(), bytes)) throw new IllegalArgumentException(label + "内容与文件格式不符，请重新上传。");
            content.add(new ImageInputBlock(file.mimeType(), bytes));
        }
        content.addAll(prompt.getContent());
        var result = new ArrayList<>(messages);
        result.set(
                result.size() - 1,
                ChatMessage.builder()
                        .role(prompt.getRole())
                        .name(prompt.getName())
                        .id(prompt.getId())
                        .timestamp(prompt.getTimestamp())
                        .metadata(prompt.getMetadata())
                        .content(content)
                        .build());
        return result;
    }

    private static boolean matchesMime(String mime, byte[] data) {
        if (data.length < 12) return false;
        var header = java.nio.ByteBuffer.wrap(data);
        return switch (mime) {
            case "image/jpeg" -> (header.getInt(0) >>> 8) == 0xffd8ff;
            case "image/png" -> header.getLong(0) == 0x89504e470d0a1a0aL;
            case "image/webp" -> header.getInt(0) == 0x52494646 && header.getInt(8) == 0x57454250;
            default -> false;
        };
    }
}
