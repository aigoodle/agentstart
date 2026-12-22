package io.aigoodle.plugin.video;

import io.aigoodle.artifact.VideoCaptionService.Request;
import java.util.Locale;

final class VideoCaptions {
    static void validate(Request request) {
        if (request == null || request.headline() == null || request.headline().length() > 80
                || request.cues() == null || request.cues().size() > 200
                || request.headline().isBlank() && request.cues().isEmpty())
            throw new IllegalArgumentException("请检查标题和字幕内容。");
        var style = request.style();
        if (style == null || !validColor(style.color()) || !validColor(style.background())
                || !(style.fontSize() >= 24 && style.fontSize() <= 80)
                || !(style.bottom() >= 5 && style.bottom() <= 45))
            throw new IllegalArgumentException("字幕样式无效。");
        double end = 0;
        int length = 0;
        for (var cue : request.cues()) {
            if (cue == null || cue.text() == null || cue.text().isBlank()
                    || cue.text().length() > 120 || (length += cue.text().length()) > 2000
                    || !(cue.startFraction() >= end && cue.endFraction() > cue.startFraction()
                            && cue.endFraction() <= 1))
                throw new IllegalArgumentException("字幕内容或时间范围无效。");
            end = cue.endFraction();
        }
    }

    private static boolean validColor(String color) {
        return color != null && color.matches("(?i)transparent|#[a-f0-9]{6}([a-f0-9]{2})?");
    }

    private static String color(String css) {
        if (css.equalsIgnoreCase("transparent")) return "&HFF000000";
        int alpha = css.length() == 9 ? 255 - Integer.parseInt(css.substring(7), 16) : 0;
        return String.format(Locale.ROOT, "&H%02X", alpha) + css.substring(5, 7) + css.substring(3, 5) + css.substring(1, 3);
    }

    static String text(String raw) {
        return raw.strip().replaceAll("\\p{Cc}|\\p{Zl}|\\p{Zp}", " ")
                .replace('{', '｛').replace('}', '｝').replace('\\', '＼');
    }

    static String stamp(int cs) {
        return String.format(Locale.ROOT, "0:%02d:%02d.%02d", cs / 6000, cs / 100 % 60, cs % 100);
    }

    static String ass(Request request, DigitalHumanFfmpeg.Media media) {
        int height = (int) Math.round(720.0 * media.height() / media.width());
        int total = (int) Math.round(media.seconds() * 100);
        var style = request.style();
        String background = color(style.background());
        boolean box = !background.startsWith("&HFF");
        var output = new StringBuilder("""
                [Script Info]
                ScriptType: v4.00+
                PlayResX: 720
                PlayResY: %d
                ScaledBorderAndShadow: yes
                [V4+ Styles]
                Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
                Style: Caption,Noto Sans CJK SC,%d,%s,&H00FFFFFF,&H00111111,%s,-1,0,0,0,100,100,0,0,%d,%d,0,2,44,44,%d,1
                Style: Title,Noto Sans CJK SC,50,&H00FFFFFF,&H00FFFFFF,&H00111111,&H8C362314,-1,0,0,0,100,100,0,0,4,2,0,8,58,58,%d,1
                [Events]
                Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
                """.formatted(height, Math.round(style.fontSize()), color(style.color()), background,
                        box ? 4 : 1, style.stroke() ? 2 : 0, Math.round(height * style.bottom() / 100), Math.round(height * .08)));
        if (!request.headline().isBlank()) {
            output.append("Dialogue: 0,0:00:00.00,").append(stamp(total))
                    .append(",Title,,0,0,0,,").append(text(request.headline())).append('\n');
        }
        for (var cue : request.cues()) {
            int start = (int) Math.round(cue.startFraction() * total);
            int end = (int) Math.round(cue.endFraction() * total);
            if (end <= start) throw new IllegalArgumentException("字幕过多，请缩短文案。");
            output.append("Dialogue: 0,").append(stamp(start)).append(',').append(stamp(end))
                    .append(",Caption,,0,0,0,,").append(text(cue.text())).append('\n');
        }
        return output.toString();
    }
}
