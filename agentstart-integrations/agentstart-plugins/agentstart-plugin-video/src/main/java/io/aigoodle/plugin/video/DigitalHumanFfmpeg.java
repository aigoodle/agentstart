package io.aigoodle.plugin.video;

import static io.aigoodle.plugin.video.DigitalHumanComposer.Mode.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** All media paths are private local files. No user strings are interpolated into filter expressions. */
final class DigitalHumanFfmpeg {
    private static final long MAX_PROBE_BYTES = 4 * 1024 * 1024;
    private static final Pattern DIMENSIONS = Pattern.compile("#dimensions 0: (\\d+)x(\\d+)");
    private final Path dir;
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);

    DigitalHumanFfmpeg(Path dir) {
        this.dir = dir;
    }

    record Media(Path path, String format, int width, int height, double seconds, double audioSeconds) {}

    static String executable() {
        String configured = System.getenv("DIGITAL_HUMAN_FFMPEG");
        if (configured != null && !configured.isBlank())
            return Path.of(configured).getParent() == null
                    ? configured
                    : Path.of(configured).toAbsolutePath().toString();
        for (String root : List.of(".", "agentstart-server")) {
            var path = Path.of(root, ".local/bin/ffmpeg");
            if (Files.isRegularFile(path) && Files.isExecutable(path))
                return path.toAbsolutePath().toString();
        }
        return "ffmpeg";
    }

    List<String> command() {
        return new ArrayList<>(List.of(
                executable(),
                "-nostdin",
                "-hide_banner",
                "-loglevel",
                "error",
                "-xerror",
                "-max_alloc",
                "268435456",
                "-filter_threads",
                "2",
                "-filter_complex_threads",
                "2",
                "-y"));
    }

    static void input(List<String> cmd, Path file, String format) {
        cmd.addAll(List.of(
                "-protocol_whitelist",
                "file",
                "-threads",
                "2",
                "-max_pixels",
                "16777216",
                "-f",
                format,
                "-i",
                file.toString()));
    }

    // Inspect decoded frames rather than trusting filename extensions or user-provided duration metadata.
    // framecrc provides fixed units (30 fps, 48 kHz) without a second ffprobe binary.
    Media inspect(Path file, String mime) throws IOException {
        String format =
                switch (mime) {
                    case "video/mp4", "video/quicktime" -> "mov";
                    case "video/webm" -> "matroska";
                    case "image/png" -> "png_pipe";
                    case "image/jpeg" -> "jpeg_pipe";
                    case "image/webp" -> "webp_pipe";
                    default -> throw new IllegalArgumentException("不支持的素材类型。");
                };
        boolean image = mime.startsWith("image/");
        var cmd = command();
        input(cmd, file, format);
        Path report = dir.resolve("frames.txt");
        cmd.addAll(List.of(
                "-map",
                "0:V:0",
                "-map",
                "0:a:0?",
                "-threads",
                "2",
                "-c:v",
                "wrapped_avframe",
                "-c:a",
                "pcm_s16le",
                "-ac",
                "2",
                "-ar",
                "48000",
                "-vf",
                "fps=30",
                "-t",
                "121",
                "-fs",
                Long.toString(MAX_PROBE_BYTES),
                "-f",
                "framecrc",
                report.toString()));
        run(cmd);
        if (Files.size(report) >= MAX_PROBE_BYTES) throw new IllegalArgumentException("素材帧数超出限制。");
        int width = 0, height = 0;
        double video = 0, audio = 0;
        try (var reader = Files.newBufferedReader(report)) {
            for (String line; (line = reader.readLine()) != null; ) {
                var dimensions = DIMENSIONS.matcher(line);
                if (dimensions.matches()) {
                    width = Integer.parseInt(dimensions.group(1));
                    height = Integer.parseInt(dimensions.group(2));
                } else if (line.startsWith("0,") || line.startsWith("1,")) {
                    String[] columns = line.split(",", 5);
                    double end = Double.parseDouble(columns[2]) + Double.parseDouble(columns[3]);
                    if (line.startsWith("0,")) video = Math.max(video, end / 30);
                    else audio = Math.max(audio, end / 48000);
                }
            }
        }
        if (width < 2
                || height < 2
                || width > 8192
                || height > 8192
                || (long) width * height > (image ? 16777216 : 8294400)
                || video <= 0) throw new IllegalArgumentException("未找到有效画面，视频请使用 4K 以内的素材。");
        if (!image && (video < 0.1 || video > 120 || audio > 120.1))
            throw new IllegalArgumentException("请选择时长 0.1 至 120 秒的视频。");
        return new Media(file, format, width, height, video, audio);
    }

    Path render(DigitalHumanComposer.Edit edit, Media base, Media insert) throws IOException {
        var mode = edit.mode();
        double duration = base.seconds();
        double start = mode == SHOWCASE ? 0 : edit.start();
        double end = mode == SHOWCASE ? duration : edit.end();
        if (end > duration + 0.05 || start >= duration) throw new IllegalArgumentException("所选区间超出了原视频时长。");
        end = Math.min(end, duration);
        double span = end - start;
        double length =
                switch (mode) {
                    case TRIM -> span;
                    case CUT -> duration - span;
                    default -> duration;
                };
        if (length < 0.099999 || span < 0.099999) throw new IllegalArgumentException("编辑区间和保留的视频均需至少 0.1 秒。");
        if (mode == REPLACE) {
            if (insert.audioSeconds() > 0 && Math.abs(insert.audioSeconds() - insert.seconds()) > 0.25)
                throw new IllegalArgumentException("请使用音画时长一致的替换视频。");
            double factor = insert.seconds() / span;
            if (factor < 0.5 - 1e-6 || factor > 2 + 1e-6)
                throw new IllegalArgumentException("替换视频时长须为选中区间的 0.5 至 2 倍，请调整文案或区间。");
        }
        var cmd = command();
        input(cmd, base.path(), base.format());
        if (insert != null) input(cmd, insert.path(), insert.format());
        return encode(cmd, filters(mode, base, insert, start, end), length);
    }

    Path caption(Media base) throws IOException {
        var cmd = command();
        input(cmd, base.path(), base.format());
        String video = "[0:V:0]fps=30,pad=ceil(iw/2)*2:ceil(ih/2)*2,setpts=PTS-STARTPTS,ass=captions.ass[v]";
        String audio = audioSource(base, 0) + ",apad,atrim=end=" + time(base.seconds()) + "[a]";
        return encode(cmd, video + ";" + audio, base.seconds());
    }

    private Path encode(List<String> cmd, String filters, double length) throws IOException {
        Path result = dir.resolve("result.mp4");
        cmd.addAll(List.of(
                "-filter_complex",
                filters,
                "-map",
                "[v]",
                "-map",
                "[a]",
                "-map_metadata",
                "-1",
                "-map_chapters",
                "-1",
                "-c:v",
                "libx264",
                "-threads",
                "2",
                "-preset",
                "veryfast",
                "-crf",
                "19",
                "-pix_fmt",
                "yuv420p",
                "-c:a",
                "aac",
                "-b:a",
                "160k",
                "-movflags",
                "+faststart",
                "-t",
                time(length),
                "-fs",
                Long.toString(DigitalHumanComposer.MAX_VIDEO_BYTES),
                result.toString()));
        run(cmd);
        if (Files.size(result) >= DigitalHumanComposer.MAX_VIDEO_BYTES)
            throw new IllegalArgumentException("输出视频不完整或超过了 100 MB，请缩短时长。");
        var output = inspect(result, "video/mp4");
        if (Math.abs(output.seconds() - length) > 0.067 || Math.abs(output.audioSeconds() - length) > 0.067)
            throw new IllegalArgumentException("输出视频音画长度不符合预期，请检查原片。");
        return result;
    }

    private static String filters(DigitalHumanComposer.Mode mode, Media base, Media insert, double start, double end) {
        // Preserve the base aspect ratio, cap the longer edge at full HD and use even H.264 sizes.
        double scale = Math.min(1, 1920.0 / Math.max(base.width(), base.height()));
        int width = even(base.width() * scale), height = even(base.height() * scale);
        String from = time(start), to = time(end);
        String video = "[0:V:0]fps=30,scale=" + width + ":" + height + ",setsar=1,setpts=PTS-STARTPTS";
        String audio = audioSource(base, 0) + ",apad,atrim=end=" + time(base.seconds());
        if (mode == TRIM) {
            return video + ",trim=start=" + from + ":end=" + to + ",setpts=PTS-STARTPTS[v];" + audio + ",atrim=start="
                    + from + ":end=" + to + ",asetpts=PTS-STARTPTS[a]";
        }
        if (mode == CUT) {
            video += ",select='lt(t," + from + ")+gte(t," + to + ")',setpts=N/(30*TB)[v]";
        } else {
            String clip = "[1:V:0]settb=AVTB,setpts=(PTS-STARTPTS)";
            if (mode == REPLACE) {
                clip += "*" + time((end - start) / insert.seconds()) + "+" + from + "/TB,scale=" + width + ":" + height
                        + ":force_original_aspect_ratio=decrease:force_divisible_by=2,pad=" + width + ":" + height
                        + ":(ow-iw)/2:(oh-ih)/2";
            } else {
                clip += "+" + from + "/TB,scale=" + even(width * 0.54) + ":" + even(height * 0.26)
                        + ":force_original_aspect_ratio=decrease:force_divisible_by=2";
            }
            // Keep the bottom 22% available for caption rendering in the editor.
            String position = mode == REPLACE ? "0:0" : "(W-w)/2:H*0.78-h";
            video += "[base];" + clip + ",setsar=1[item];[base][item]overlay=" + position
                    + ":eof_action=repeat:enable='gte(t," + from + ")*lt(t," + to + ")'[v]";
        }
        if (mode == SHOWCASE || mode == OVERLAY) return video + ";" + audio + "[a]";
        return video + ";" + spliceAudio(audio, base, insert, start, end);
    }

    private static String audioSource(Media media, int index) {
        String input = media.audioSeconds() > 0
                ? "[" + index + ":a:0]aresample=48000:async=1:first_pts=0"
                : "anullsrc=r=48000:cl=stereo";
        return input + ",aformat=sample_fmts=fltp:channel_layouts=stereo";
    }

    private static String spliceAudio(String audio, Media base, Media insert, double start, double end) {
        var pieces = new ArrayList<String>();
        var graph = new ArrayList<String>();
        boolean prefix = start > 0.00001, suffix = end < base.seconds() - 0.00001;
        if (prefix || suffix)
            graph.add(audio + (prefix && suffix ? ",asplit[before][after]" : prefix ? "[before]" : "[after]"));
        if (prefix) {
            graph.add("[before]atrim=end=" + time(start) + ",asetpts=PTS-STARTPTS[first]");
            pieces.add("[first]");
        }
        if (insert != null) {
            String replacement = audioSource(insert, 1);
            if (insert.audioSeconds() > 0) {
                double speed = insert.audioSeconds() / (end - start);
                // Split extreme boundary values across two atempo filters so no speech is discarded.
                double first = Math.clamp(speed, 0.5, 2.0);
                replacement += ",atempo=" + time(first);
                if (first != speed) replacement += ",atempo=" + time(Math.clamp(speed / first, 0.5, 2.0));
            }
            graph.add(replacement + ",apad,atrim=end=" + time(end - start) + ",asetpts=PTS-STARTPTS[new]");
            pieces.add("[new]");
        }
        if (suffix) {
            graph.add("[after]atrim=start=" + time(end) + ",asetpts=PTS-STARTPTS[last]");
            pieces.add("[last]");
        }
        graph.add(String.join("", pieces) + "concat=n=" + pieces.size() + ":v=0:a=1[a]");
        return String.join(";", graph);
    }

    private static int even(double value) {
        return Math.max(2, (int) Math.round(value / 2) * 2);
    }

    private static String time(double value) {
        return String.format(Locale.ROOT, "%.8f", value);
    }

    void run(List<String> cmd) {
        Process process;
        try {
            var builder = new ProcessBuilder(cmd)
                    .directory(dir.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.environment().keySet().retainAll(List.of("PATH", "SystemRoot", "TEMP", "TMP"));
            process = builder.start();
        } catch (IOException e) {
            throw new DigitalHumanComposer.CompositionFailure("视频合成服务不可用，请检查 FFmpeg 配置。");
        }
        try {
            if (!process.waitFor(deadline - System.nanoTime(), TimeUnit.NANOSECONDS))
                throw new DigitalHumanComposer.CompositionFailure("视频合成超时，请缩短时长或降低分辨率。");
            if (process.exitValue() != 0) throw new IllegalArgumentException("无法处理素材，请检查视频或图片格式及完整性。");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new DigitalHumanComposer.CompositionFailure("视频合成已中断。");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
