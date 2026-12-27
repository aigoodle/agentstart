package io.aigoodle.server.sandbox;

import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.skill.service.SkillSandbox;

/** SSE 连接正常关闭并不代表进程成功，必须看到明确的终止事件。 */
final class ExecutionStream {
    private ExecutionStream() {}

    static SkillSandbox.Result parse(String stream) {
        var stdout = new StringBuilder();
        var stderr = new StringBuilder();
        for (String line : stream.lines().toList()) {
            if (line.isBlank() || line.startsWith(":") || line.startsWith("event:")) continue;
            var event = JsonUtils.readTree(
                    line.startsWith("data:") ? line.substring(5).strip() : line);
            String text = event.path("text").asText("");
            switch (event.path("type").asText()) {
                case "stdout" -> stdout.append(text);
                case "stderr" -> stderr.append(text);
                case "error" -> {
                    return new SkillSandbox.Result(
                            stdout.toString(), stderr.isEmpty() ? "脚本失败或超时" : stderr.toString(), false);
                }
                case "execution_complete" -> {
                    return new SkillSandbox.Result(
                            stdout.toString(),
                            stderr.toString(),
                            event.path("exit_code").asInt(0) == 0);
                }
            }
        }
        throw new PlatformException("skill_sandbox_incomplete", "未收到沙箱执行完成事件", null);
    }
}
