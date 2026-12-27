package io.aigoodle.knowledge.reader;

import io.aigoodle.knowledge.reader.model.BlockType;
import io.aigoodle.knowledge.reader.model.DocumentBlock;
import io.aigoodle.knowledge.reader.model.ParsedDocument;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Images have no text layer. Parsing and preview never dispatch a recognition request. */
public class ImageDocumentReader implements DocumentReader {
    static final String OCR_WARNING = "图片没有文字层，需开启 OCR 并配置插件默认连接。";

    @Override
    public String getName() {
        return "image";
    }

    @Override
    public boolean supports(String filename) {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        return name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png");
    }

    @Override
    public String read(byte[] bytes, String filename) {
        return "";
    }

    @Override
    public ParsedDocument parse(byte[] bytes, String filename) {
        String mime = filename.toLowerCase(Locale.ROOT).endsWith(".png") ? "image/png" : "image/jpeg";
        return ParsedDocument.builder()
                .filename(filename)
                .parser(getName())
                .mediaType(mime)
                .blocks(List.of(DocumentBlock.builder()
                        .type(BlockType.IMAGE)
                        .page(1)
                        .text("")
                        .metadata(Map.of("ocrRequired", true))
                        .build()))
                .warnings(List.of(OCR_WARNING))
                .build();
    }
}
