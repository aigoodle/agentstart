package io.aigoodle.model.video;

/** Speech for a single video submission. Never persist or log temporary audio addresses. */
@FunctionalInterface
public interface VideoNarrator {
    /** Only local avatar renderers accept private in-memory WAV data. */
    interface InlineWav extends VideoNarrator {}

    /** Only these safe failure reasons may enter task records. */
    enum Problem {
        MODEL("语音模型或接口不存在（HTTP 404），请核对模型是否已下线"),
        PERMISSION("配音鉴权失败，请检查模型授权和地域"),
        LIMIT("语音服务请求受限，请检查配额"),
        REJECTED("语音服务拒绝了请求，请检查音色、文案和模型参数"),
        CONNECTION("语音服务连接失败或超时"),
        RESPONSE("语音服务未返回完整音频"),
        ADDRESS("配音下载地址不符合安全要求"),
        DOWNLOAD("配音文件下载失败，请检查对象存储网络"),
        FORMAT("配音文件格式异常，无法确认 WAV 时长");

        private final String message;

        Problem(String message) {
            this.message = message;
        }

        public String code() {
            return "narration_" + name().toLowerCase(java.util.Locale.ROOT);
        }

        public String speechMessage() {
            return message;
        }

        public String message() {
            return message + "，未提交视频任务。";
        }
    }

    final class Failure extends IllegalArgumentException {
        private final Problem problem;

        public Failure(Problem problem) {
            super(problem.message());
            this.problem = problem;
        }

        public Problem problem() {
            return problem;
        }
    }

    record Audio(String url, double seconds) {
        public Audio {
            if (url == null || url.isBlank() || !Double.isFinite(seconds) || seconds <= 0)
                throw new IllegalArgumentException("Invalid narration audio");
        }

        @Override
        public String toString() {
            return "Audio[seconds=" + seconds + "]";
        }
    }

    default java.util.Set<String> voices() {
        return java.util.Set.of();
    }

    default String defaultVoice() {
        throw new IllegalArgumentException("请选择配音音色");
    }

    Audio synthesize(String text, String voice, double rate);
}
