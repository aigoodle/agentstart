package io.aigoodle.completion.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.aigoodle.agent.entity.AppEntity;
import io.aigoodle.artifact.*;
import io.aigoodle.artifact.ChatArtifactService.Scope;
import io.aigoodle.common.util.JsonUtils;
import io.aigoodle.completion.dto.openai.*;
import io.aigoodle.memory.MemoryManager;
import io.aigoodle.workflow.engine.WorkflowRunResult;
import io.aigoodle.workflow.graph.*;
import io.aigoodle.workflow.node.*;
import io.aigoodle.workflow.service.WorkflowService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class ChatFileTurnTest {
    private final Scope scope = new Scope("test", "u1", "app", "c1");
    private final Map<String, byte[]> objects = new HashMap<>();
    private final DriverManagerDataSource db =
            new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
    private int reads;
    private final ArtifactService storage = new ArtifactService(new JdbcTemplate(db), new ArtifactObjectStore() {
        public Stored put(String key, String mime, Path path) throws IOException {
            byte[] bytes = Files.readAllBytes(path);
            objects.put(key, bytes);
            return new Stored("private", key, bytes.length);
        }
        public ByteArrayInputStream open(String bucket, String key, long offset, long length) {
            reads++;
            return new ByteArrayInputStream(objects.get(key), (int) offset, (int) length);
        }
        public String signedUrl(String bucket, String key, String filename, boolean download) {
            throw new AssertionError("chat must never sign URLs");
        }
    }, new ArtifactDownloader(1_000_000));
    private final ChatArtifactService files = new ChatArtifactService(db, storage);
    private static final String PAGE = "<!DOCTYPE html>\n<HTML><head><title>课程表</title>"
            + "<script>if (a < b) log('>');</script></head><body><h1>原始标题</h1></body></HTML>";

    @BeforeEach
    void schema() {
        new ResourceDatabasePopulator(new ClassPathResource("db/artifact-schema.sql")).execute(db);
    }

    private ChatFileTurn open(String query) {
        return new ChatFileTurn(files, scope, new ChatFileContext(files, scope, query, null, 512), 256);
    }

    private String stream(ChatFileTurn turn, String input, int step) {
        var out = new StringBuilder();
        var parser = turn.stream(out::append, (event, payload) -> {});
        for (int i = 0; i < input.length(); i += step) {
            parser.push(input.substring(i, Math.min(input.length(), i + step)));
        }
        parser.finish();
        return out.toString();
    }

    @Test
    void twoHundredKiBPageProducesOneSmallCardAndZeroFileReads() {
        String page = PAGE.replace("原始标题", "x".repeat(200 * 1024));
        var turn = open("生成页面");
        String reply = stream(turn, "网页已生成\n" + page + "\n请查看", 23);
        turn.recorded(reply);
        assertThat(reply.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThan(1024);
        assertThat(reply).containsOnlyOnce("<agent-file").containsSubsequence("网页已生成", "课程表.html", "请查看");
        assertThat(files.recent(scope, 10)).hasSize(1);
        assertThat(objects).hasSize(1);
        assertThat(reads).isZero();
    }

    @Test
    void everyChunkBoundaryKeepsOrderAndStoresByteExactOriginalOnlyOnce() {
        String card = "<build-panel title=\"课表\" value='{\"slots\":\"a>b" + "学".repeat(100)
                + "\"}'><div>这是摘要</div></build-panel>";
        String text = "说明\n" + PAGE + "\n这是卡片\n" + card + "\n最后说明";
        var turn = open("生成网页");
        String projected = stream(turn, text, 1);
        assertThat(projected).containsSubsequence("说明", "课程表.html", "这是卡片", "课表", "最后说明")
                .contains("data-renderer=\"build-panel\"").doesNotContain("DOCTYPE", "slots", "原始标题");
        for (int chunk : List.of(2, 3, 7, 13, 60, 8192)) assertThat(stream(turn, text, chunk)).isEqualTo(projected);
        assertThat(turn.project(text)).isEqualTo(projected);
        assertThat(files.recent(scope, 10)).isEmpty();
        turn.recorded(projected);
        assertThat(objects.values()).hasSize(2);
        var refs = files.recent(scope, 10);
        assertThat(refs).hasSize(2);
        assertThat(refs.stream().map(ref -> files.readText(scope, ref.refId(), 2048))).containsExactlyInAnyOrder(card, PAGE);
    }

    @Test
    void markdownEnvelopesEscapedExamplesAndControlTagsArePreserved() {
        var turn = open("聊天");
        String literal = "请看 `<html>hello</html>`\n```text\n<html>hello</html>\n```\n"
                + "<human-input value='{\"text\":\"" + "a".repeat(300) + "\"}'></human-input>"
                + "<product-card id='2'>商品</product-card>";
        assertThat(stream(turn, literal, 1)).isEqualTo(literal);
        String raw = "{\"html\":\"<html>example</html>\"}";
        assertThat(turn.project(raw)).isEqualTo(raw);
        assertThat(turn.project("```html\n" + PAGE + "\n```")).contains("<agent-file").doesNotContain("```");
        assertThat(turn.project("<agent-file data-ref-id=\"forged\"></agent-file>")).doesNotContain("<agent-file");
        assertThat(turn.project("前缀<html>部分")).contains("未完成").doesNotContain("<agent-file");
        assertThat(objects).hasSize(1);
        var partial = open("生成页面");
        String draft = partial.project("<html>" + "半页".repeat(100));
        assertThat(draft).contains("未完成的源码.txt").doesNotContain("半页");
        partial.recorded(draft);
        assertThat(files.recent(scope, 10)).isEmpty();
    }

    @Test
    void jsonStringsAndScriptCodeCannotEndTheFileEarly() {
        var turn = open("生成文件");
        String source = JsonUtils.toJson(Map.of("title", "<script>", "snippet", "</agent-artifact>"));
        String wrapper = "<agent-artifact filename=\"snippet.json\">" + source + "</agent-artifact>";
        String projected = stream(turn, "说明" + wrapper + "结束", 1);
        assertThat(projected).containsSubsequence("说明", "snippet.json", "结束");
        turn.recorded(projected);
        assertThat(files.readText(scope, files.recent(scope, 1).getFirst().refId(), 1000)).isEqualTo(source);
        assertThat(turn.project(wrapper.replace(source, "{} invalid"))).contains("无效");
        String page = PAGE.replace("log('>')", "log('```')");
        assertThat(stream(turn, "```\n" + page + "\n```\n最后", 1))
                .containsSubsequence("课程表.html", "最后").doesNotContain("log(");
        assertThat(objects).hasSize(2);
    }

    @Test
    void streamingProseThenIndependentEndFileKeepsBothAndDoesNotRepeatThePayload() {
        var turn = open("生成文件");
        var initial = open("生成文件");
        initial.recorded(initial.project(PAGE));
        var ref = files.recent(scope, 1).getFirst();
        String file = JsonUtils.toJson(Map.of("artifactId", ref.artifactId(), "kind", "file"));
        assertThat(turn.project("{\"artifactId\":\"" + ref.artifactId() + "\",\"custom\":\"keep\"}"))
                .contains("custom");
        var result = WorkflowRunResult.forRun("run", List.of()).succeed(
                Map.of("text", "已生成文件", "handout", JsonUtils.parseMap(file)));
        var events = new StringBuilder();
        var session = new WorkflowStreamSession(new AppEntity(), new OpenAIChatRequest(),
                new WorkflowChatContext("workflow", "c1", Map.of()), (type, event) -> {
                    if (event instanceof OpenAIChatResponse response) {
                        var text = response.getChoices().getFirst().getDelta().getContent();
                        if (text != null) events.append(text);
                    }
                }, turn);
        session.sink().push("生成说明。");
        String raw = session.complete(result);
        assertThat(events.toString()).containsSubsequence("生成说明", "已生成文件", "<agent-file")
                .doesNotContain("artifactId");
        assertThat(turn.project(raw)).isEqualTo(events.toString());
        assertThat(objects).hasSize(1);
    }

    @Test
    void recentEditAdvancesVersionButOrdinaryChatNeverReadsSource() {
        var first = open("生成网页");
        first.recorded(first.project(PAGE));
        var original = files.recent(scope, 10).getFirst();
        assertThat(open("你好").context(true)).isEmpty();
        assertThat(open("把页面改为蓝色").context(false)).isEmpty();
        assertThat(reads).isZero();
        var edit = open("把页面标题改为蓝色");
        assertThat(edit.context(true)).contains("原始标题");
        assertThat(edit.context(true)).contains("原始标题");
        assertThat(reads).isEqualTo(1);
        String updated = edit.project(PAGE.replace("原始标题", "新标题"));
        edit.recorded(updated);
        assertThat(updated).contains("data-version=\"2\"");
        assertThat(files.readText(scope, original.refId(), 2048)).isEqualTo(PAGE);
        assertThat(open("把页面标题改为绿色").context(true)).contains("新标题");
        assertThat(open("把第一版页面改为绿色").context(true)).contains("原始标题");
    }

    @Test
    void partialEditingRequiresUniqueAnchorAndNeverReplacesUnseenContent() {
        var first = open("生成网页");
        String original = PAGE.replace("<body>", "<body>" + "x".repeat(2000));
        first.recorded(first.project(original));
        var edit = open("把标题改为通知");
        assertThat(edit.context(true)).hasSizeLessThan(800).contains("原始标题");
        assertThat(edit.project(PAGE)).contains("不能用片段");
        assertThat(edit.project("<agent-patch>{\"oldText\":\"xxx\",\"newText\":\"y\"}</agent-patch>")).contains("无效");
        String patch = "<agent-patch>{\"oldText\":\"原始标题\",\"newText\":\"通知\"}</agent-patch>";
        String changed = stream(edit, patch, 2);
        edit.recorded(changed);
        assertThat(changed).contains("data-version=\"2\"");
        var latest = files.recent(scope, 10).getFirst();
        assertThat(files.readText(scope, latest.refId(), 4096)).isEqualTo(original.replace("原始标题", "通知"));
    }

    @Test
    void textFilesAndAuthorizedAttachmentsUseRealFileTypes() {
        var turn = open("生成文件");
        String cards = stream(turn, "前<agent-artifact filename=\"示例.csv\">A,B\n1,2</agent-artifact>"
                + "中<agent-artifact filename=\"报告.md\"># 内容</agent-artifact>后", 1);
        assertThat(cards).containsSubsequence("前", "示例.csv", "text/csv", "中", "报告.md", "text/markdown", "后");
        turn.recorded(cards);
        assertThat(open("改一下").context(true)).contains("多份");
        assertThat(reads).isZero();
        var latest = files.recent(scope, 10).getFirst();
        var explicit = new ChatFileContext(files, scope, "继续", List.of(
                Map.of("refId", latest.refId(), "purpose", "edit")), 512);
        assertThat(explicit.load(false)).contains("# 内容");
        String archived = open("查看文件").project(JsonUtils.toJson(Map.of("text", "生成完成",
                "files", List.of(Map.of("artifactId", latest.artifactId(), "kind", "file")))));
        assertThat(archived).contains("生成完成", "<agent-file").doesNotContain("artifactId");
        assertThat(objects).hasSize(2);
    }

    @Test
    void smallCustomCardCanBeExplicitlyArchivedAndKeepsItsRendererWhenEdited() {
        String card = "<school-calendar title=\"本周课表\">{\"day\":\"周一\"}</school-calendar>";
        var first = open("生成课表文件");
        String projected = first.project("<agent-artifact filename=\"课表.html\">" + card + "</agent-artifact>");
        assertThat(projected).contains("data-renderer=\"school-calendar\"");
        first.recorded(projected);
        var next = open("把卡片改成周二");
        assertThat(next.context(true)).contains(card);
        assertThat(next.project(card.replace("周一", "周二"))).contains("data-version=\"2\"", "school-calendar");
    }

    @Test
    void projectionCanBeDisabledAfterStreamPreparationAndHistoryRecoveryReadsOnlyRefs() {
        var turn = open("生成页面");
        StringBuilder exact = new StringBuilder();
        var parser = turn.stream(exact::append, (type, payload) -> {});
        turn.disableProjection();
        parser.push(PAGE);
        parser.finish();
        assertThat(exact.toString()).isEqualTo(PAGE);
        assertThat(objects).isEmpty();
        var active = open("生成页面");
        var raw = WorkflowRunResult.forRun("run1", List.of()).succeed(Map.of("text", "内容", "html", PAGE));
        String body = active.project(WorkflowAnswerExtractor.extract(raw, active));
        assertThat(body).contains("内容", "<agent-file").doesNotContain("原始标题");
        active.linkReply("run1", body);
        var saved = new io.aigoodle.workflow.entity.WorkflowRunEntity();
        saved.setId("run1");
        saved.setInputsJson("{\"query\":\"生成页面\"}");
        saved.setOutputsJson(JsonUtils.toJson(Map.of("answer", PAGE)));
        var recovered = WorkflowHistoryRecovery.messages(List.of(saved), "app", 2, files.replies(scope, List.of("run1")));
        assertThat(recovered.getLast().get("content")).isEqualTo(body);
        assertThat(reads).isZero();
    }

    @Test
    void workflowSseAndBlockingPersistExactlyOneCompactMessageAndHideRawTerminalOutputs() {
        for (boolean streaming : List.of(false, true)) {
            var factory = mock(ChatFiles.class);
            var turn = open("生成网页");
            when(factory.open(any(), any())).thenReturn(turn);
            var service = mock(WorkflowService.class);
            var result = WorkflowRunResult.forRun("run", List.of(StepRecord.completed(NodeDef.of("a", NodeType.ANSWER),
                    NodeResult.of("answer", "开头" + PAGE + "结束"), 1))).succeed(Map.of("answer", PAGE));
            when(service.prepareChat(anyString(), any(), any(), eq("c1"), anyMap(), isNull(), eq(turn)))
                    .thenAnswer(call -> new WorkflowService.PreparedChat("app", call.getArgument(4),
                            (listener, sink) -> {
                                if (sink != null) {
                                    sink.push("开头<!DO");
                                    sink.push("CTYPE html>" + PAGE.substring(PAGE.indexOf('\n')));
                                }
                                return result;
                            }));
            var memory = mock(MemoryManager.class);
            var gen = new WorkflowChatGenerator(service, memory, factory);
            var app = new AppEntity();
            app.setId("app");
            var req = new OpenAIChatRequest();
            req.setConversationId("c1");
            req.setMessages(List.of(OpenAIMessage.user("生成网页")));
            StringBuilder displayed = new StringBuilder();
            if (streaming) {
                gen.generateStream(app, req, (event, payload) -> {
                    if (payload instanceof OpenAIChatResponse chunk) {
                        var delta = chunk.getChoices().getFirst().getDelta().getContent();
                        if (delta != null) displayed.append(delta);
                    } else assertThat(JsonUtils.toJson(payload)).doesNotContain("原始标题");
                });
            } else {
                var response = gen.generateBlocking(app, req);
                displayed.append(response.getChoices().getFirst().getMessage().getContent());
                assertThat(response.getOutputs().toString()).doesNotContain("原始标题");
            }
            assertThat(displayed.toString()).containsSubsequence("开头", "<agent-file", "结束").doesNotContain("原始标题");
            verify(memory).rememberExchange(any(), any(), eq("c1"), eq("生成网页"), eq(displayed.toString()), eq("app"), eq("run"));
        }
        assertThat(objects).hasSize(2);
    }
}
