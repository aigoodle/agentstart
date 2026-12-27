package io.aigoodle.knowledge.chunk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import io.aigoodle.knowledge.config.ProcessRule;
import io.aigoodle.knowledge.enums.ChunkingTemplate;
import io.aigoodle.knowledge.reader.DocumentExtractor;
import io.aigoodle.knowledge.reader.model.BlockType;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DocumentChunkRegressionTest {
    private final DocumentExtractor extractor = new DocumentExtractor();
    private final StructuredDocumentChunker chunker = new StructuredDocumentChunker(new ChunkerRegistry(List.of()));

    @Test
    void hardSplitCountsOverlapPreservesSeparatorsAndCodePoints() {
        assertThat(RecursiveSplitter.split("文".repeat(512), new TextSplitSettings(List.of(), 256, 50)))
                .extracting(String::length).containsExactly(256, 256, 100);
        String text = "甲。乙。丙😀丁";
        var parts = RecursiveSplitter.split(text, new TextSplitSettings(List.of("。"), 3, 0));
        assertThat(String.join("", parts)).isEqualTo(text);
        assertThat(parts).allMatch(piece -> TokenCounter.count(piece) <= 3);
        assertThat(RecursiveSplitter.split("abc😀abc😀", new TextSplitSettings(List.of(), 1, 0)))
                .containsExactly("abc😀", "abc😀");
        assertThat(RecursiveSplitter.split("甲##乙##丙", new TextSplitSettings(List.of("##"), 2, 0)))
                .containsExactly("甲##", "乙##", "丙");
    }

    @Test
    void markdownFencesAreSingleIndentedBlocksAndTablesRetainHeadersWithinBudget() {
        String code = "```py\nif ok:\n    print(1)\n```";
        String source = "# 标题\n" + code + "\n| 名 | 值 |\n| --- | --- |\n" + "| 数据 | 测试 |\n".repeat(8);
        var parsed = extractor.parseFile(source.getBytes(StandardCharsets.UTF_8), "sample.md");
        assertThat(parsed.getBlocks()).extracting(b -> b.getType())
                .containsExactly(BlockType.HEADING, BlockType.CODE, BlockType.TABLE);
        ProcessRule rule = new ProcessRule();
        rule.setTemplate(ChunkingTemplate.STRUCTURE_AWARE);
        rule.setChunkTokens(20);
        var chunks = chunker.chunk(parsed, rule, Map.of());
        assertThat(chunks.getFirst().getContent()).contains(code);
        assertThat(chunks).hasSizeGreaterThan(2).allMatch(chunk -> chunk.tokenCount() <= 20);
        assertThat(chunks.subList(1, chunks.size())).allMatch(c -> c.getContent().contains("| 名 | 值 |"));
        var csv = extractor.parseFile("item,note\na,\"hello,there\"".getBytes(StandardCharsets.UTF_8), "sample.CSV");
        assertThat(csv.getParser()).isEqualTo("csv");
        assertThat(csv.getBlocks().getFirst().getType()).isEqualTo(BlockType.TABLE);
        assertThat(csv.text()).contains("hello,there");
    }

    @Test
    void headingAndQuestionAreIncludedInTheTokenLimit() {
        var rule = new ProcessRule();
        rule.setChunkTokens(10);
        rule.setOverlapTokens(2);
        for (var template : List.of(ChunkingTemplate.MARKDOWN, ChunkingTemplate.STRUCTURE_AWARE, ChunkingTemplate.QA)) {
            rule.setTemplate(template);
            String text = (template == ChunkingTemplate.QA ? "问：价格\n答：" : "# 商品\n") + "货".repeat(100);
            var parsed = extractor.parseFile(text.getBytes(StandardCharsets.UTF_8), "product.md");
            assertThat(chunker.chunk(parsed, rule, Map.of())).isNotEmpty().allMatch(c -> c.tokenCount() <= 10);
        }
    }

    @Test
    void overlapKeepsSixtyPercentAndStopsPathologicalAmplification() {
        assertThat(RecursiveSplitter.split("文".repeat(18), new TextSplitSettings(List.of(), 10, 6)))
                .extracting(String::length).containsExactly(10, 10, 10);
        assertThatThrownBy(() -> RecursiveSplitter.split("中".repeat(10_000),
                        new TextSplitSettings(List.of(), 1024, 1023)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("重叠");
        assertThat(RecursiveSplitter.split("甲\n乙\n丙", new TextSplitSettings(List.of("\n"), 1, 100)))
                .containsExactly("甲", "乙", "丙");
        assertThat(RecursiveSplitter.split(" \n\t ", new TextSplitSettings(List.of("\n"), 1, 100))).isEmpty();
    }

    @Test
    void parentChildHardSplitDoesNotDuplicateTheTail() {
        var rule = new ProcessRule();
        rule.setTemplate(ChunkingTemplate.PARENT_CHILD);
        rule.setChunkTokens(512);
        rule.setOverlapTokens(0);
        var parsed = extractor.parseFile("文".repeat(900).getBytes(StandardCharsets.UTF_8), "input.txt");
        assertThat(chunker.chunk(parsed, rule, Map.of())).extracting(Chunk::tokenCount).containsExactly(512, 388);
    }

    @Test
    void structuredMetadataScansPagesOnceAndKeepsEachBlockIndependent() {
        var rule = new ProcessRule();
        rule.setTemplate(ChunkingTemplate.STRUCTURE_AWARE);
        rule.setChunkTokens(5);
        rule.setOverlapTokens(0);
        var source = ("字".repeat(100) + "\n\n末页").getBytes(StandardCharsets.UTF_8);
        var parsed = spy(extractor.parseFile(source, "sample.md"));
        parsed.getBlocks().getFirst().setPage(1);
        parsed.getBlocks().getLast().setPage(2);
        var parts = chunker.chunk(parsed, rule, Map.of());
        verify(parsed).pageCount();
        assertThat(parts).hasSize(21).allMatch(c -> Integer.valueOf(2).equals(c.getMetadata().get("pageCount")));
        assertThat(parts.getFirst().getMetadata()).containsEntry("page", 1);
        assertThat(parts.getLast().getMetadata()).containsEntry("page", 2);
    }

    @Test
    void longHeadingsAndTableHeadersAreNotRepeatedForEachBodyToken() {
        var rule = new ProcessRule();
        rule.setChunkTokens(20);
        rule.setOverlapTokens(0);
        String heading = "题".repeat(19);
        String body = "字".repeat(200);
        var parsed = extractor.parseFile(("# " + heading + "\n" + body).getBytes(StandardCharsets.UTF_8), "sample.md");
        for (var template : List.of(ChunkingTemplate.MARKDOWN, ChunkingTemplate.STRUCTURE_AWARE)) {
            rule.setTemplate(template);
            var parts = chunker.chunk(parsed, rule, Map.of());
            assertThat(parts).hasSize(10).allMatch(c -> heading.equals(c.getMetadata().get("heading")));
            assertThat(parts.stream().map(Chunk::getContent).collect(Collectors.joining())).isEqualTo(body);
        }
        rule.setTemplate(ChunkingTemplate.STRUCTURE_AWARE);
        for (int length : List.of(17, 18, 19, 80)) {
            String table = "|" + "列".repeat(length) + "|\n|---|\n|" + body + "|";
            var tableDoc = extractor.parseFile(table.getBytes(StandardCharsets.UTF_8), "sample.md");
            var parts = chunker.chunk(tableDoc, rule, Map.of());
            assertThat(parts).hasSizeLessThan(20).allMatch(c -> c.tokenCount() > 0 && c.tokenCount() <= 20);
            assertThat(parts.stream().map(Chunk::getContent).collect(Collectors.joining())).isEqualTo(table);
        }
    }

    @Test
    void splittingOversizedFencesRetainsIndentationAndLiteralHeadings() {
        var rule = new ProcessRule();
        rule.setChunkTokens(5);
        rule.setOverlapTokens(0);
        rule.setIncludeHeadingContext(false);
        String code = "````python\nif ok:\n    print(1)\n\n\n    print(2)\n```\n# literal\n    print(3)\n````";
        var parsed = extractor.parseFile(("# title\n" + code).getBytes(StandardCharsets.UTF_8), "sample.md");
        for (var template : List.of(ChunkingTemplate.MARKDOWN, ChunkingTemplate.STRUCTURE_AWARE)) {
            rule.setTemplate(template);
            var parts = chunker.chunk(parsed, rule, Map.of());
            assertThat(parts).hasSizeGreaterThan(1).allMatch(c -> c.tokenCount() > 0 && c.tokenCount() <= 5)
                    .allMatch(c -> "title".equals(c.getMetadata().get("heading")));
            assertThat(parts.stream().map(Chunk::getContent).collect(Collectors.joining())).isEqualTo(code);
            assertThat(TextCleaner.clean("before   text\n" + code + "\nafter   text", rule))
                    .isEqualTo("before text\n" + code + "\nafter text");
        }
    }
}
