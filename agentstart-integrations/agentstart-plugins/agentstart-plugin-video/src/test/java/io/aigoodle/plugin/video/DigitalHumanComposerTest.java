package io.aigoodle.plugin.video;

import static io.aigoodle.plugin.video.DigitalHumanComposer.Mode.*;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.aigoodle.artifact.*;
import io.aigoodle.connector.ConnectorKey;
import io.aigoodle.connector.connection.ConnectorConnectionService.ResolvedConnection;
import io.aigoodle.connector.execution.*;
import io.aigoodle.plugin.host.PluginHostFactory;
import io.aigoodle.plugin.runtime.PluginConnectorProvider;
import io.aigoodle.plugin.video.DigitalHumanComposer.Edit;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class DigitalHumanComposerTest {
    @TempDir
    Path dir;

    private final Map<String, byte[]> objects = new HashMap<>();
    private ArtifactService artifacts;
    private DigitalHumanComposer service;
    private DriverManagerDataSource source;
    private ArtifactObjectStore store;

    @BeforeEach
    void setup() {
        source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(source);
        store = new ArtifactObjectStore() {
            public Stored put(String key, String mime, Path path) throws Exception {
                objects.put(key, Files.readAllBytes(path));
                return new Stored("private", key, Files.size(path));
            }

            public String signedUrl(String bucket, String key, String name, boolean download) {
                throw new AssertionError("Composition must not use external URLs.");
            }

            public InputStream open(String bucket, String key, long offset, long length) {
                return new ByteArrayInputStream(objects.get(key), (int) offset, (int) length);
            }
        };
        artifacts = new ArtifactService(new JdbcTemplate(source), store, new ArtifactDownloader(1024 * 1024));
        service = new DigitalHumanComposer(artifacts);
    }

    private String upload(Path path, String mime) {
        return artifacts
                .storeLocalFile(
                        "t",
                        "u",
                        "conversation",
                        "test",
                        "source",
                        path.getFileName().toString(),
                        mime,
                        path)
                .artifactId();
    }

    private Path compose(Edit edit) throws Exception {
        var result = service.compose(identity("t", "u"), edit);
        assertThat(result.artifactId()).isNotIn(edit.baseId(), edit.insertId());
        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.mimeType()).isEqualTo("video/mp4");
        assertThat(artifacts.get("t", "u", result.artifactId()).conversationId())
                .isEqualTo("conversation");
        Path path = dir.resolve(result.artifactId() + ".mp4");
        try (var stream = artifacts.open("t", "u", result.artifactId(), 0, result.byteSize())) {
            Files.copy(stream, path);
        }
        return path;
    }

    private ConnectorExecutionContext identity(String tenant, String owner) {
        return new ConnectorExecutionContext(
                UUID.randomUUID().toString(), tenant, owner, null, null, "run", "compose", Map.of());
    }

    private PluginConnectorProvider provider() throws Exception {
        var provider = new PluginConnectorProvider(
                List.of(new VideoCompositionPlugin(artifacts)),
                request -> new ResolvedConnection(Map.of(), Map.of()),
                new PluginHostFactory(List.of(), Map.of()));
        provider.setArtifactService(artifacts);
        return provider;
    }

    private ConnectorExecutionRequest request(ConnectorExecutionContext identity, Map<String, Object> inputs) {
        return new ConnectorExecutionRequest(
                new ConnectorKey("plugin", "media.compose"), "compose", null, null, inputs, identity);
    }

    @Test
    void applicationDiscoversComposeAlongsideVideoGeneration() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        ArtifactAutoConfiguration.class,
                        VideoPluginAutoConfiguration.class,
                        io.aigoodle.plugin.config.PluginAutoConfiguration.class,
                        com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration.class,
                        org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration
                                .class))
                .withBean(javax.sql.DataSource.class, () -> source)
                .withBean(ArtifactObjectStore.class, () -> store)
                .withBean(
                        io.aigoodle.model.video.VideoModelService.class,
                        () -> new io.aigoodle.model.video.VideoModelService(null, null, null, null))
                .withBean(
                        io.aigoodle.model.service.CredentialCodec.class,
                        () -> new io.aigoodle.model.service.CredentialCodec(
                                new io.aigoodle.common.crypto.AesGcmTextEncryptor("test-composition-secret")))
                .run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBean(PluginConnectorProvider.class).discover())
                            .extracting(item -> item.key().connectorId())
                            .contains("media.compose", "media.video");
                });
    }

    @Test
    void discoversSynchronousPluginAndRejectsMissingOrInvalidInputs() throws Exception {
        var provider = provider();
        var connector = provider.discover().getFirst();
        assertThat(connector.key()).isEqualTo(new ConnectorKey("plugin", "media.compose"));
        var action = connector.action("compose");
        assertThat(action.metadata()).containsEntry("executionMode", "SYNC");
        assertThat(action.timeout()).isEqualTo(java.time.Duration.ofSeconds(240));
        var id = identity("t", "u");
        var invalidTime =
                provider.execute(request(id, Map.of("mode", "CUT", "baseId", "123", "start", "NaN", "end", "1")));
        assertThat(invalidTime.success()).isFalse();
        assertThat(invalidTime.error().code()).isEqualTo("invalid_composition");
        var noInsert =
                provider.execute(request(id, Map.of("mode", "REPLACE", "baseId", "123", "start", "0", "end", "1")));
        assertThat(noInsert.success()).isFalse();
        assertThatThrownBy(() ->
                        provider.execute(request(id, Map.of("mode", "TRIM", "baseId", "123", "tenantId", "other"))))
                .isInstanceOf(io.aigoodle.connector.ConnectorException.class);
        assertThat(objects).isEmpty();
    }

    @Test
    void workflowActionChecksIdentityAndArchivesExactlyOneReadyArtifact() throws Exception {
        requireFfmpeg();
        String base = video("red", 400, 2);
        var provider = provider();
        Map<String, Object> inputs = Map.of("mode", "TRIM", "baseId", base, "start", "0.25", "end", 1.25);
        artifacts.configureApplications((tenant, id) -> "app".equals(id) ? "digital-human" : null);
        var context = new ConnectorExecutionContext(
                "current:compose",
                "t",
                "u",
                null,
                null,
                "current",
                "compose",
                Map.of("conversationId", "new-conversation", "appId", "app"));
        var command = request(context, inputs);
        var result = provider.execute(command);
        assertThat(result.success()).as(String.valueOf(result.error())).isTrue();
        var data = (Map<?, ?>) result.data();
        assertThat(data).hasSize(2);
        assertThat(data.get("text")).isInstanceOf(String.class);
        var files = (List<?>) data.get("files");
        assertThat(files).hasSize(1);
        var file = (Map<?, ?>) files.getFirst();
        String id = (String) file.get("artifactId");
        assertThat(file)
                .isEqualTo(
                        Map.of("artifactId", id, "kind", "video", "url", "/agent-start/artifacts/" + id + "/content"));
        assertThat(artifacts.file("t", "u", id).status()).isEqualTo("READY");
        var stored = artifacts.get("t", "u", id);
        assertThat(stored.conversationId()).isEqualTo("new-conversation");
        assertThat(stored.executionId()).isEqualTo("current:compose");
        assertThat(stored.runId()).isEqualTo("current");
        assertThat(stored.nodeId()).isEqualTo("compose");
        assertThat(objects.keySet()).anyMatch(key -> key.startsWith("artifacts/digital-human/"));
        assertThat(provider.execute(command).data()).isEqualTo(result.data());
        assertThat(provider.execute(request(identity("t", "other"), inputs)).success())
                .isFalse();
        assertThat(provider.execute(request(identity("other", "u"), inputs)).success())
                .isFalse();
        assertThat(objects).hasSize(2);
    }

    @Test
    void trimsWebmAndRejectsOverlongSources() throws Exception {
        requireFfmpeg();
        Path webm = dir.resolve("movie.webm");
        ffmpeg(
                "-f",
                "lavfi",
                "-i",
                "color=blue:s=160x240:d=1:r=24",
                "-c:v",
                "libvpx-vp9",
                "-threads",
                "2",
                webm.toString());
        String video = upload(webm, "video/webm");
        var result = compose(new Edit(TRIM, video, null, 0.1, 0.8));
        duration(result, 0.7);
        color(result, 0.3, 80, 2);
        Path tooLong = dir.resolve("long.mp4");
        ffmpeg("-f", "lavfi", "-i", "color=red:s=16x16:d=122:r=1", "-c:v", "libx264", tooLong.toString());
        String id = upload(tooLong, "video/mp4");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> compose(new Edit(TRIM, id, null, 0.0, 1.0)))
                .withMessageContaining("120");
    }

    @Test
    void validatesPermissionsTypesAndIntervalsBeforeLaunchingFfmpeg() throws Exception {
        String id = upload(Files.writeString(dir.resolve("base.mp4"), "test"), "video/mp4");
        String png = upload(Files.writeString(dir.resolve("insert.png"), "test"), "image/png");
        var edit = new Edit(OVERLAY, id, png, 0.0, 1.0);
        assertThatIllegalArgumentException().isThrownBy(() -> service.compose(identity("t", "other"), edit));
        assertThatIllegalArgumentException().isThrownBy(() -> service.compose(identity("other", "u"), edit));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.compose(identity("t", "u"), new Edit(REPLACE, id, png, 0.0, 1.0)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.compose(identity("t", "u"), new Edit(TRIM, id, null, Double.NaN, 1.0)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.compose(identity("t", "u"), new Edit(CUT, id, null, 3.0, 1.0)));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> service.compose(identity("t", "u"), new Edit(SHOWCASE, id, "file:///etc", null, null)));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> upload(Files.write(dir.resolve("large.mp4"), new byte[1024 * 1024 + 1]), "video/mp4"));
        assertThat(objects).hasSize(2);
    }

    @Test
    void overlayAndShowcasePreserveSpeechAndUseLowerPartOfFrame() throws Exception {
        requireFfmpeg();
        String base = video("red", 400, 3);
        String insert = video("blue", 800, 0.5);
        Path image = dir.resolve("image.png");
        ffmpeg("-f", "lavfi", "-i", "color=lime:s=88x88", "-frames:v", "1", image.toString());
        String picture = upload(image, "image/png");
        var showcase = compose(new Edit(SHOWCASE, base, picture, null, null));
        color(showcase, 1, 30, 0);
        color(showcase, 1, 150, 1);
        color(showcase, 1, 200, 0);
        tone(showcase, 1, 400);
        var overlay = compose(new Edit(OVERLAY, base, insert, 0.5, 2.5));
        color(overlay, 0.2, 156, 0);
        color(overlay, 0.7, 156, 2);
        color(overlay, 2.0, 156, 2);
        color(overlay, 2.7, 156, 0);
        tone(overlay, 1, 400);
        duration(overlay, 3);
        assertThat(artifacts.file("t", "u", base).status()).isEqualTo("READY");
        assertThat(objects).hasSize(5);
    }

    @Test
    void replacementFitsWholeNewClipAndPreservesSurroundingSpeech() throws Exception {
        requireFfmpeg();
        String base = video("red", 400, 3);
        String insert = video("blue", 800, 1.5);
        Path result = compose(new Edit(REPLACE, base, insert, 1.0, 2.0));
        color(result, 0.5, 100, 0);
        color(result, 1.5, 100, 2);
        color(result, 2.5, 100, 0);
        tone(result, 0.3, 400);
        tone(result, 1.3, 800);
        tone(result, 2.3, 400);
        duration(result, 3);
        assertThatIllegalArgumentException().isThrownBy(() -> compose(new Edit(REPLACE, base, insert, 0.0, 0.5)));
        assertThatIllegalArgumentException().isThrownBy(() -> compose(new Edit(CUT, base, null, 0.0, 3.0)));
        assertThatIllegalArgumentException().isThrownBy(() -> compose(new Edit(TRIM, base, null, 0.0, 4.0)));
        String previous = result.getFileName().toString().replace(".mp4", "");
        var cut = compose(new Edit(CUT, previous, null, 1.0, 2.0));
        duration(cut, 2);
        color(cut, 1.2, 100, 0);
        tone(cut, 1.2, 400);
    }

    @Test
    void silentSourceSupportsTrimCutAndDubbedReplacement() throws Exception {
        requireFfmpeg();
        String base = video("red", 0, 3);
        String insert = video("blue", 700, 1);
        Path trim = compose(new Edit(TRIM, base, null, 0.5, 2.0));
        duration(trim, 1.5);
        tone(trim, 0.5, 0);
        Path cut = compose(new Edit(CUT, base, null, 0.0, 1.0));
        duration(cut, 2);
        Path result = compose(new Edit(REPLACE, base, insert, 0.0, 1.5));
        tone(result, 0.4, 700);
        tone(result, 2.0, 0);
        duration(result, 3);
        var silent = compose(new Edit(REPLACE, base, base, 0.0, 3.0));
        tone(silent, 1, 0);
        duration(silent, 3);
        String corrupt = upload(Files.writeString(dir.resolve("bad.mp4"), "not a video"), "video/mp4");
        assertThatIllegalArgumentException().isThrownBy(() -> compose(new Edit(TRIM, corrupt, null, 0.0, 1.0)));
    }

    @Test
    void timelineChecksOwnershipAndCombinesStillsClipsCaptionsAndAudio() throws Exception {
        requireFfmpeg();
        Path picture = dir.resolve("image.png");
        ffmpeg("-f", "lavfi", "-i", "color=red:s=320x200", "-frames:v", "1", picture.toString());
        var still = upload(picture, "image/png");
        var clip = video("blue", 700, 1);
        var plugin = provider();
        Map<String, Object> timeline = Map.of(
                "title",
                "午夜来信",
                "ratio",
                "9:16",
                "clips",
                List.of(
                        Map.of("artifactId", still, "duration", 1, "subtitle", "你好，林夏"),
                        Map.of("artifactId", clip, "duration", 2)));
        Map<String, Object> args = Map.of("mode", "TIMELINE", "timeline", timeline);
        assertThat(plugin.execute(request(identity("t", "other"), args)).success())
                .isFalse();
        assertThat(plugin.execute(request(identity("other", "u"), args)).success())
                .isFalse();
        var result = plugin.execute(request(identity("t", "u"), args));
        assertThat(result.success()).as(String.valueOf(result.error())).isTrue();
        var file = (Map<?, ?>) ((List<?>) ((Map<?, ?>) result.data()).get("files")).getFirst();
        String id = (String) file.get("artifactId");
        var artifact = artifacts.file("t", "u", id);
        assertThat(artifact.filename()).isEqualTo("午夜来信.mp4");
        Path movie = dir.resolve("drama.mp4");
        try (var input = artifacts.open("t", "u", id, 0, artifact.byteSize())) {
            Files.copy(input, movie);
        }
        var media = new DigitalHumanFfmpeg(dir).inspect(movie, "video/mp4");
        assertThat(media.width()).isEqualTo(720);
        assertThat(media.height()).isEqualTo(1280);
        duration(movie, 3);
        color(movie, 0.5, 80, 0);
        color(movie, 2.5, 80, 2);
        tone(movie, 0.25, 0);
        tone(movie, 1.25, 700);
        tone(movie, 2.25, 0);
        assertThat(objects).hasSize(3);
    }

    @Test
    void boundsTimelineAndEscapesSubtitleEvents() {
        var clip = Map.of("artifactId", "123", "duration", 61, "subtitle", "{\\pos(1,1)}\nDialogue: 0,\\N");
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        ShortDramaTimeline.parse(Map.of("ratio", "1:1", "title", "a", "clips", List.of(clip, clip))));
        var timeline = ShortDramaTimeline.parse(Map.of("ratio", "16:9", "title", "a", "clips", List.of(clip)));
        assertThat(timeline.captions(timeline.clips().getFirst()))
                .doesNotContain("{", "\\N")
                .containsOnlyOnce("\nDialogue:");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> ShortDramaTimeline.parse(Map.of(
                        "ratio", "16:9", "title", "a", "clips", List.of(Map.of("url", "file:/x", "duration", 1)))));
    }

    private VideoCaptionService.Request captions(double end) {
        var style = new VideoCaptionService.Style("#ffe543", "#111827dd", true, 48, 16);
        var cue = new VideoCaptionService.Cue("你好，世界。{\\pos(0,0)}\nDialogue: 0,", 0, end);
        return new VideoCaptionService.Request("欢迎", style, List.of(cue));
    }

    @Test
    void captionTimelineUsesActualDurationAndEscapesAss() {
        var media = new DigitalHumanFfmpeg.Media(dir, "mov", 720, 1280, 8, 8);
        String ass = VideoCaptions.ass(captions(.5), media);
        assertThat(ass).contains("PlayResY: 1280", "&H0043e5ff", "&H22271811", "0:00:04.00,Caption")
                .doesNotContain("{", "\\pos");
        assertThat(ass.lines().filter(line -> line.startsWith("Dialogue:")).count()).isEqualTo(2);
        assertThatThrownBy(() -> VideoCaptions.validate(captions(1.1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VideoCaptions.validate(captions(Double.NaN))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void captionArchivesPlayableCopyWithoutOverwritingOrExposingSource() throws Exception {
        requireFfmpeg();
        var id = video("black", 400, 2);
        var plugin = new VideoCompositionPlugin(artifacts);
        assertThatThrownBy(() -> plugin.caption("t", "other", id, captions(1)))
                .isInstanceOf(IllegalArgumentException.class);
        var result = plugin.caption("t", "u", id, captions(1));
        assertThat(result.artifactId()).isNotEqualTo(id);
        assertThat(artifacts.get("t", "u", id).status()).isEqualTo("READY");
        assertThat(artifacts.get("t", "u", result.artifactId()).conversationId()).isEqualTo("conversation");
        var movie = dir.resolve("captioned.mp4");
        try (var stream = artifacts.open("t", "u", result.artifactId(), 0, result.byteSize())) {
            Files.copy(stream, movie);
        }
        duration(movie, 2);
        var pixels = dir.resolve("caption.gray");
        ffmpeg("-i", movie.toString(), "-frames:v", "1", "-pix_fmt", "gray", "-f", "rawvideo", pixels.toString());
        var frame = Files.readAllBytes(pixels);
        assertThat(java.util.stream.IntStream.range(120 * 160, frame.length)
                .anyMatch(index -> (frame[index] & 255) > 120)).isTrue();
    }

    private static void requireFfmpeg() throws Exception {
        try {
            var p = new ProcessBuilder(DigitalHumanFfmpeg.executable(), "-version")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            assumeTrue(p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0, "FFmpeg required");
        } catch (java.io.IOException unavailable) {
            assumeTrue(false, "FFmpeg required");
        }
    }

    private String video(String color, int tone, double seconds) throws Exception {
        var input = dir.resolve(UUID.randomUUID() + ".mp4");
        List<String> cmd =
                new ArrayList<>(List.of("-f", "lavfi", "-i", "color=" + color + ":s=160x240:r=30:d=" + seconds));
        if (tone > 0) cmd.addAll(List.of("-f", "lavfi", "-i", "sine=frequency=" + tone + ":duration=" + seconds));
        cmd.addAll(List.of("-c:v", "libx264", "-c:a", "aac", input.toString()));
        ffmpeg(cmd.toArray(String[]::new));
        return upload(input, "video/mp4");
    }

    private void duration(Path path, double seconds) throws Exception {
        var media = new DigitalHumanFfmpeg(dir).inspect(path, "video/mp4");
        assertThat(media.seconds()).isCloseTo(seconds, within(0.04));
        assertThat(media.audioSeconds()).isCloseTo(seconds, within(0.04));
    }

    private void color(Path path, double time, int y, int channel) throws Exception {
        Path rgb = dir.resolve("pixel.rgb");
        ffmpeg(
                "-ss",
                "" + time,
                "-i",
                path.toString(),
                "-vf",
                "crop=4:4:78:" + y,
                "-frames:v",
                "1",
                "-pix_fmt",
                "rgb24",
                "-f",
                "rawvideo",
                rgb.toString());
        assertThat(Files.readAllBytes(rgb)[channel] & 255)
                .as("channel %d at %.2fs", channel, time)
                .isGreaterThan(180);
    }

    private void tone(Path path, double time, int expected) throws Exception {
        Path pcm = dir.resolve("audio.pcm");
        ffmpeg(
                "-ss",
                "" + time,
                "-i",
                path.toString(),
                "-t",
                "0.25",
                "-ac",
                "1",
                "-ar",
                "8000",
                "-f",
                "s16le",
                pcm.toString());
        var samples = ByteBuffer.wrap(Files.readAllBytes(pcm))
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer();
        assertThat(samples.remaining()).isGreaterThan(1950);
        int count = 0, previous = 0;
        while (samples.hasRemaining()) {
            int value = samples.get();
            if (previous < 0 && value >= 0) count++;
            previous = value;
        }
        assertThat(count * 4).as("frequency at %.2fs", time).isCloseTo(expected, within(16));
    }

    private static void ffmpeg(String... args) throws Exception {
        var cmd = new ArrayList<>(
                List.of(DigitalHumanFfmpeg.executable(), "-nostdin", "-hide_banner", "-loglevel", "error", "-y"));
        cmd.addAll(List.of(args));
        var p = new ProcessBuilder(cmd)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
        try {
            assertThat(p.waitFor(15, TimeUnit.SECONDS)).isTrue();
            assertThat(p.exitValue()).isZero();
        } finally {
            p.destroyForcibly();
        }
    }
}
