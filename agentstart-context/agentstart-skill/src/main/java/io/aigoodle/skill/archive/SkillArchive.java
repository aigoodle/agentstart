package io.aigoodle.skill.archive;

import static io.aigoodle.skill.archive.SkillBundle.invalid;

import com.github.junrar.Archive;
import io.aigoodle.common.exception.PlatformException;
import java.io.*;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.GZIPInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;

/** 只读内存中的白名单文件，不把归档路径交给宿主文件系统。 */
public final class SkillArchive {
    public static final int MAX_UPLOAD = 1024 * 1024;
    private static final int MAX_FILE = 64 * 1024;
    private final Map<String, byte[]> files = new HashMap<>();
    private String root;
    private int entries;

    private SkillArchive() {}

    public static SkillBundle read(String filename, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_UPLOAD) throw invalid("请上传不超过 1 MiB 的技能包");
        var archive = new SkillArchive();
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".zip")) archive.zip(bytes);
            else if (name.endsWith(".rar")) archive.rar(bytes);
            else if (name.endsWith(".gz") || name.endsWith(".tgz")) archive.gzip(bytes);
            else throw invalid("支持 ZIP、RAR4、TAR.GZ、TGZ 和单文件 GZ");
            byte[] manifest = archive.files.get("SKILL.md");
            if (manifest == null) throw invalid("缺少 SKILL.md");
            return SkillBundle.parse(manifest, archive.files.get("scripts/main.py"));
        } catch (PlatformException failure) {
            throw failure;
        } catch (Exception failure) {
            throw invalid("无法读取技能包，请检查格式、加密状态、UTF-8 编码与 YAML 字段");
        }
    }

    private void zip(byte[] bytes) throws IOException {
        try (var zip = ZipFile.builder()
                .setSeekableByteChannel(new SeekableInMemoryByteChannel(bytes))
                .get()) {
            var entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (!java.util.Arrays.equals(
                        entry.getRawName(), entry.getName().getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    throw invalid("ZIP 文件名编码或路径不规范");
                if (!zip.canReadEntryData(entry)
                        || entry.isUnixSymlink()
                        || entry.getGeneralPurposeBit().usesEncryption()) throw invalid("不支持链接或加密文件");
                String key = check(entry.getName(), entry.getSize(), entry.isDirectory());
                if (key == null) continue;
                try (var stream = zip.getInputStream(entry)) {
                    byte[] content = limited(stream, MAX_FILE);
                    var crc = new CRC32();
                    crc.update(content);
                    if (crc.getValue() != entry.getCrc() || content.length != entry.getSize())
                        throw invalid("ZIP 文件校验失败");
                    files.put(key, content);
                }
            }
        }
    }

    private void gzip(byte[] bytes) throws IOException {
        // 先限制完整解压流，再解析 TAR，避免依赖攻击者声明的文件大小。
        try (var gzip = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            byte[] raw = limited(gzip, 192 * 1024);
            if (raw.length >= 3 && raw[0] == '-' && raw[1] == '-' && raw[2] == '-') {
                check("SKILL.md", raw.length, false);
                files.put("SKILL.md", raw);
                return;
            }
            try (var tar = new TarArchiveInputStream(new ByteArrayInputStream(raw))) {
                for (var entry = tar.getNextEntry(); entry != null; entry = tar.getNextEntry()) {
                    if (entry.isSparse()
                            || (!entry.isFile() && !entry.isDirectory())
                            || entry.isSymbolicLink()
                            || entry.isLink()) throw invalid("TAR 只允许普通文件");
                    String key = check(entry.getName(), entry.getSize(), entry.isDirectory());
                    if (key != null) files.put(key, limited(tar, MAX_FILE));
                }
            }
        }
    }

    private void rar(byte[] bytes) throws Exception {
        try (var archive = new Archive(new ByteArrayInputStream(bytes))) {
            if (archive.isPasswordProtected()) throw invalid("禁止加密包");
            for (var entry : archive.getFileHeaders()) {
                if (entry.isSplitAfter()
                        || entry.isSplitBefore()
                        || entry.isSolid()
                        || (entry.getFileAttr() & 0170000) == 0120000) throw invalid("不支持分卷、固实或链接条目");
                String key =
                        check(entry.getFileName().replace('\\', '/'), entry.getFullUnpackSize(), entry.isDirectory());
                if (key == null) continue;
                // 不能只依赖 RAR 头的声明大小，逐次限制解压器的真实写入。
                var output = new ByteArrayOutputStream();
                archive.extractFile(entry, new FilterOutputStream(output) {
                    @Override
                    public void write(byte[] data, int offset, int length) throws IOException {
                        if (length > MAX_FILE - output.size()) throw invalid("解压文件过大");
                        out.write(data, offset, length);
                    }

                    @Override
                    public void write(int data) throws IOException {
                        if (output.size() >= MAX_FILE) throw invalid("解压文件过大");
                        out.write(data);
                    }
                });
                if (output.size() != entry.getFullUnpackSize()) throw invalid("RAR 文件不完整");
                files.put(key, output.toByteArray());
            }
        }
    }

    private String check(String path, long size, boolean directory) {
        if (++entries > 12 || size < 0 || size > MAX_FILE || path.length() > 200) throw invalid("文件数量或大小超出限制");
        if (path.startsWith("./")) path = path.substring(2);
        if (directory) {
            if (size != 0 || !path.matches("(?:[\\p{L}0-9_-]+(?:/scripts)?/?)?")) throw invalid("非法目录");
            return null;
        }
        var match = java.util.regex.Pattern.compile("([\\p{L}0-9_-]+/)?(SKILL\\.md|scripts/main\\.py)")
                .matcher(path);
        if (!match.matches()) throw invalid("只允许 SKILL.md 和可选的 scripts/main.py");
        String prefix = match.group(1) == null ? "" : match.group(1);
        String key = match.group(2);
        if ((root != null && !root.equals(prefix)) || files.containsKey(key)) throw invalid("文件必须位于同一技能目录且不能重复");
        root = prefix;
        return key;
    }

    private static byte[] limited(InputStream input, int max) throws IOException {
        byte[] bytes = input.readNBytes(max + 1);
        if (bytes.length > max) throw invalid("解压数据过大");
        return bytes;
    }
}
