package io.aigoodle.skill.service;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.skill.archive.SkillArchive;
import java.io.*;
import java.util.zip.*;
import org.apache.commons.compress.archivers.tar.*;
import org.junit.jupiter.api.Test;

class SkillArchiveTest {
    static final String DOCUMENT = "---\nname: report\ndescription: 汇总报表\n---\n核对数据";

    static byte[] zip(String extra, String content) {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("report/SKILL.md"));
            zip.write(DOCUMENT.getBytes(UTF_8));
            if (extra != null) {
                zip.putNextEntry(new ZipEntry(extra));
                zip.write(content.getBytes(UTF_8));
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return bytes.toByteArray();
    }

    private static byte[] gzip(String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) {
            gzip.write(text.getBytes(UTF_8));
        }
        return bytes.toByteArray();
    }

    @Test
    void acceptsStoredRar4() {
        // 未压缩的 RAR4 归档，只包含一份 UTF-8 的 SKILL.md。
        var rar = java.util.Base64.getDecoder()
                .decode(
                        "UmFyIRoHAM+QcwAADQAAAAAAAAAWYHQAgCgALgAAAC4AAAACijd4/oo6g1cUMAgAIAAAAFNLSUxMLm1kLS0tCm5hbWU6IHJlcG9ydApkZXNjcmlwdGlvbjogaGVsbG8KLS0tClJlcG9ydMQ9ewBABwA=");
        assertEquals("hello", SkillArchive.read("report.rar", rar).description());
    }

    @Test
    void acceptsGzipAndTar() throws Exception {
        assertEquals("汇总报表", SkillArchive.read("SKILL.md.gz", gzip(DOCUMENT)).description());
        var bytes = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(bytes))) {
            var entry = new TarArchiveEntry("./SKILL.md");
            entry.setSize(DOCUMENT.getBytes(UTF_8).length);
            tar.putArchiveEntry(entry);
            tar.write(DOCUMENT.getBytes(UTF_8));
            tar.closeArchiveEntry();
        }
        assertEquals(
                "report", SkillArchive.read("report.tgz", bytes.toByteArray()).name());
    }

    @Test
    void rejectsUnsafePathsOversizeAndManifestOverrides() {
        for (String path : java.util.List.of(
                "../scripts/main.py",
                "/SKILL.md",
                "report/evil.sh",
                "other/SKILL.md",
                "scripts/main.py",
                "report/../SKILL.md",
                "report\\scripts\\main.py")) {
            assertThrows(PlatformException.class, () -> SkillArchive.read("report.zip", zip(path, "abc")));
        }
        assertThrows(
                PlatformException.class,
                () -> SkillArchive.read("x.zip", zip("report/scripts/main.py", "x".repeat(66000))));
        for (String field :
                java.util.List.of("name: other", "status: PUBLISHED", "tools: [admin]", "description: bad")) {
            assertThrows(
                    PlatformException.class,
                    () -> SkillArchive.read("x.gz", gzip(DOCUMENT.replace("name:", field + "\nname:"))));
        }
        for (String field : java.util.List.of("<img>", " ", "暗\u202e示", "字".repeat(1025))) {
            assertThrows(
                    PlatformException.class, () -> SkillArchive.read("x.gz", gzip(DOCUMENT.replace("汇总报表", field))));
        }
        assertThrows(PlatformException.class, () -> SkillArchive.read("x.rar", zip(null, null)));
    }
}
