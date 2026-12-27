package io.aigoodle.skill.archive;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.aigoodle.common.exception.PlatformException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.Map;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** 包描述只接受数据字段，禁止通过清单授予工具、设置发布状态或指定执行命令。 */
public record SkillBundle(String code, String name, String description, String instructions, String script) {
    static SkillBundle parse(byte[] manifest, byte[] source) throws CharacterCodingException {
        String document = text(manifest).replace("\r\n", "\n");
        int end = document.indexOf("\n---\n", 4);
        if (!document.startsWith("---\n") || end < 0 || end > 4096) throw invalid("SKILL.md 需要以 --- 包围的 YAML 描述头");
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setNestingDepthLimit(4);
        Object header = new Yaml(new SafeConstructor(options)).load(document.substring(4, end));
        if (!(header instanceof Map<?, ?> fields)
                || !Set.of("name", "code", "description").containsAll(fields.keySet()))
            throw invalid("描述头仅支持 name、code 和 description");
        String name = field(fields.get("name"), 255);
        String code = fields.containsKey("code") ? field(fields.get("code"), 100) : name;
        String description = field(fields.get("description"), 1024);
        String instructions = document.substring(end + 5).strip();
        if (instructions.isBlank() || instructions.length() > 16384) throw invalid("技能指令需要 1–16384 个字符");
        String script = source == null ? null : text(source);
        if (script != null && (script.isBlank() || source.length > 49152)) throw invalid("入口脚本不能为空或超过 48 KiB");
        return new SkillBundle(code, name, description, instructions, script);
    }

    private static String field(Object value, int limit) {
        if (!(value instanceof String text)
                || text.isBlank()
                || text.length() > limit
                || text.codePoints()
                        .anyMatch(point -> Character.isISOControl(point)
                                || point == '<'
                                || point == '>'
                                || Character.getType(point) == Character.LINE_SEPARATOR
                                || Character.getType(point) == Character.PARAGRAPH_SEPARATOR))
            throw invalid("名称、编码及简介须为非空单行纯文本，名称最多 255 字符，简介最多 1024 字符");
        return text.strip();
    }

    private static String text(byte[] bytes) throws CharacterCodingException {
        String text = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (text.codePoints().anyMatch(point -> point == 0 || Character.getType(point) == Character.FORMAT))
            throw invalid("文件中包含隐藏控制字符");
        return text;
    }

    static PlatformException invalid(String message) {
        return new PlatformException("invalid_skill_package", message, null);
    }
}
