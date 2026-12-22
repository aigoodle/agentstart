package io.aigoodle.plugin.video;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A bounded edit list. User data never supplies paths, URLs, codecs or filter expressions. */
record ShortDramaTimeline(String title, int width, int height, boolean muted, List<Clip> clips) {
    record Clip(String artifactId, int seconds, String subtitle) {}

    static ShortDramaTimeline parse(Object raw) {
        if (!(raw instanceof Map<?, ?> values)
                || !(values.get("title") instanceof String title)
                || title.isBlank()
                || title.length() > 200
                || !(values.get("ratio") instanceof String ratio)
                || !List.of("9:16", "16:9", "1:1").contains(ratio)
                || !(values.get("clips") instanceof List<?> list)
                || list.isEmpty()
                || list.size() > 24) throw new IllegalArgumentException("请提供片名、画幅及 1 至 24 个镜头。");
        var clips = new ArrayList<Clip>();
        int total = 0;
        for (var entry : list) {
            if (!(entry instanceof Map<?, ?> clip)
                    || !(clip.get("artifactId") instanceof String id)
                    || !(clip.get("duration") instanceof Number length)
                    || length.doubleValue() != length.intValue()
                    || length.intValue() < 1
                    || length.intValue() > 120) throw new IllegalArgumentException("每个镜头须有素材和 1 至 120 秒的整数时长。");
            total += length.intValue();
            if (total > 120) throw new IllegalArgumentException("本集时长超过 120 秒，请拆分剧集。");
            String subtitle = clip.get("subtitle") instanceof String text ? text : "";
            if (subtitle.length() > 120) throw new IllegalArgumentException("单个镜头字幕请控制在 120 字以内。");
            clips.add(new Clip(id, length.intValue(), subtitle));
        }
        return new ShortDramaTimeline(
                title.strip().replaceAll("[\\p{Cc}\\\\/:*?\"<>|]", "_"),
                ratio.equals("16:9") ? 1280 : 720,
                ratio.equals("9:16") ? 1280 : 720,
                Boolean.TRUE.equals(values.get("muted")),
                List.copyOf(clips));
    }

    Path render(Path dir, DigitalHumanFfmpeg ffmpeg, Map<String, DigitalHumanFfmpeg.Media> sources) throws IOException {
        // Encode one clip at a time, bounding decoder memory. PCM avoids AAC priming gaps at each cut.
        StringBuilder manifest = new StringBuilder("ffconcat version 1.0\n");
        int total = 0;
        long bytes = 0;
        for (int i = 0; i < clips.size(); i++) {
            Clip clip = clips.get(i);
            var source = sources.get(clip.artifactId());
            var cmd = ffmpeg.command();
            DigitalHumanFfmpeg.input(cmd, source.path(), source.format());
            String size = width + ":" + height;
            String video = "[0:V:0]setpts=PTS-STARTPTS,fps=30,"
                    + "crop='min(iw,ih*" + width + "/" + height + ")':'min(ih,iw*" + height + "/" + width + ")',"
                    + "scale=" + size + ",setsar=1,tpad=stop_mode=clone:stop_duration=" + clip.seconds();
            if (!clip.subtitle().isBlank()) {
                Files.writeString(dir.resolve("captions.ass"), captions(clip));
                video += ",ass=captions.ass";
            }
            String audio = muted || source.audioSeconds() <= 0
                    ? "anullsrc=r=48000:cl=stereo"
                    : "[0:a:0]aresample=48000:async=1:first_pts=0,aformat=channel_layouts=stereo,apad";
            String filename = "clip-" + i + ".mkv";
            cmd.addAll(List.of(
                    "-filter_complex",
                    video + "[v];" + audio + "[a]",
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
                    "-preset",
                    "veryfast",
                    "-threads",
                    "2",
                    "-crf",
                    "19",
                    "-maxrate",
                    "5500k",
                    "-bufsize",
                    "6M",
                    "-bf",
                    "0",
                    "-pix_fmt",
                    "yuv420p",
                    "-c:a",
                    "pcm_s16le",
                    "-t",
                    Integer.toString(clip.seconds()),
                    filename));
            ffmpeg.run(cmd);
            bytes += Files.size(dir.resolve(filename));
            if (bytes > 130L * 1024 * 1024) throw new IllegalArgumentException("影片过大，请缩短时长。");
            manifest.append("file ")
                    .append(filename)
                    .append("\nduration ")
                    .append(clip.seconds())
                    .append('\n');
            total += clip.seconds();
        }
        Files.writeString(dir.resolve("clips.txt"), manifest);
        var join = ffmpeg.command();
        join.addAll(List.of(
                "-protocol_whitelist",
                "file",
                "-f",
                "concat",
                "-safe",
                "1",
                "-i",
                "clips.txt",
                "-c:v",
                "copy",
                "-c:a",
                "aac",
                "-b:a",
                "160k",
                "-movflags",
                "+faststart",
                "-t",
                Integer.toString(total),
                "episode.mp4"));
        ffmpeg.run(join);
        Path movie = dir.resolve("episode.mp4");
        if (Files.size(movie) > DigitalHumanComposer.MAX_VIDEO_BYTES)
            throw new IllegalArgumentException("成片超过 100 MB，请缩短时长。");
        var result = ffmpeg.inspect(movie, "video/mp4");
        if (result.width() != width
                || result.height() != height
                || Math.abs(result.seconds() - total) > 0.067
                || Math.abs(result.audioSeconds() - total) > 0.067)
            throw new IllegalArgumentException("成片尺寸或音画时长不一致，请检查素材。");
        return movie;
    }

    // ASS text is a separate file. Neutralize override tags, forced breaks and new events.
    String captions(Clip clip) {
        String text = VideoCaptions.text(clip.subtitle());
        StringBuilder ass = new StringBuilder(
                """
                [Script Info]
                ScriptType: v4.00+
                PlayResX: %d
                PlayResY: %d
                ScaledBorderAndShadow: yes
                [V4+ Styles]
                Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
                Style: Default,Noto Sans CJK SC,42,&H00FFFFFF,&H00FFFFFF,&H00101010,&H66000000,0,0,0,0,100,100,0,0,1,2,1,2,32,32,%d,1
                [Events]
                Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
                """
                        .formatted(width, height, height / 10));
        int count = text.codePointCount(0, text.length());
        int pages = Math.ceilDiv(count, 28);
        for (int page = 0; page < pages; page++) {
            int from = text.offsetByCodePoints(0, count * page / pages);
            int to = text.offsetByCodePoints(0, count * (page + 1) / pages);
            ass.append("Dialogue: 0,")
                    .append(VideoCaptions.stamp(100 * clip.seconds() * page / pages))
                    .append(',')
                    .append(VideoCaptions.stamp(100 * clip.seconds() * (page + 1) / pages))
                    .append(",Default,,0,0,0,,")
                    .append(text, from, to)
                    .append('\n');
        }
        return ass.toString();
    }
}
