package io.aigoodle.knowledge.reader;

import io.aigoodle.common.context.UserContextHolder;
import io.aigoodle.common.exception.PlatformException;
import io.aigoodle.knowledge.reader.model.BlockType;
import io.aigoodle.knowledge.reader.model.DocumentBlock;
import io.aigoodle.knowledge.reader.model.ParsedDocument;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Runs after local extraction, before the parsed document is persisted or enqueued. */
public final class DocumentOcrProcessor {
    private static final int MAX_PAGES = 20;
    private static final int MAX_BYTES = 10 * 1024 * 1024;

    private DocumentOcrProcessor() {}

    public static void enrich(DocumentOcr ocr, String tenant, ParsedDocument parsed, byte[] source) {
        enrich(ocr, tenant, UserContextHolder.currentUserId(), parsed, source, ignored -> {});
    }

    public static void enrich(
            DocumentOcr ocr,
            String tenant,
            String userId,
            ParsedDocument parsed,
            byte[] source,
            Consumer<ParsedDocument> checkpoint) {
        var pages = parsed.getBlocks().stream().filter(DocumentBlock::needsOcr).toList();
        if (pages.isEmpty()) return;
        if (ocr == null) throw new PlatformException("ocr_unavailable", "请安装 OCR 插件并配置默认连接。", null);
        if (pages.size() > MAX_PAGES) {
            throw new PlatformException("ocr_page_limit", "单次最多识别 20 页，请拆分文件后导入。", null);
        }
        boolean pdf = "application/pdf".equals(parsed.getMediaType());
        if (!pdf && !"image/png".equals(parsed.getMediaType()) && !"image/jpeg".equals(parsed.getMediaType())) {
            throw new PlatformException("ocr_format", "OCR 仅支持 PDF、PNG 和 JPEG。", null);
        }
        var warnings = new ArrayList<>(parsed.getWarnings());
        try (PDDocument document = pdf ? Loader.loadPDF(source) : null) {
            PDFRenderer renderer = pdf ? new PDFRenderer(document) : null;
            for (DocumentBlock block : pages) {
                byte[] image = pdf ? render(document, renderer, block.getPage() - 1) : source;
                if (image.length == 0 || image.length > MAX_BYTES) {
                    throw new PlatformException("ocr_image_size", "OCR 图片为空或超过 10 MiB。", null);
                }
                String text = ocr.recognize(
                        tenant, userId, UUID.randomUUID().toString(), image, pdf ? "image/png" : parsed.getMediaType());
                warnings.remove(pdf ? PdfDocumentReader.ocrWarning(block.getPage()) : ImageDocumentReader.OCR_WARNING);
                var metadata = new HashMap<>(block.getMetadata());
                metadata.remove("ocrRequired");
                metadata.put("ocr", true);
                block.setMetadata(metadata);
                block.setText(text == null ? "" : text.strip());
                if (block.getText().isBlank()) {
                    warnings.add("第 " + block.getPage() + " 页 OCR 未识别到文字。");
                } else {
                    block.setType(BlockType.PARAGRAPH);
                }
                parsed.setWarnings(warnings);
                checkpoint.accept(parsed);
            }
        } catch (IOException e) {
            throw new PlatformException("ocr_render_failed", "无法为 OCR 渲染 PDF 页面。", e);
        }
    }

    private static byte[] render(PDDocument pdf, PDFRenderer renderer, int index) throws IOException {
        var box = pdf.getPage(index).getCropBox();
        float longest = Math.max(box.getWidth(), box.getHeight());
        if (!Float.isFinite(longest) || longest <= 0) throw new IOException("Invalid PDF page size");
        float scale = Math.min(2f, 3000f / longest);
        var image = renderer.renderImage(index, scale);
        try (var bytes = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", bytes);
            return bytes.toByteArray();
        } finally {
            image.flush();
        }
    }
}
