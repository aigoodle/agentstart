package io.aigoodle.knowledge.reader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.aigoodle.common.exception.PlatformException;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class DocumentOcrProcessorTest {
    @Test
    void onlyRendersPagesWithoutTextAndPreservesPageNumbers() throws Exception {
        byte[] bytes;
        try (var pdf = new PDDocument();
                var out = new ByteArrayOutputStream()) {
            var page = new PDPage();
            pdf.addPage(page);
            pdf.addPage(new PDPage());
            try (var stream = new PDPageContentStream(pdf, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText("Native first page");
                stream.endText();
            }
            pdf.save(out);
            bytes = out.toByteArray();
        }
        var parsed = new DocumentExtractor().parseFile(bytes, "mixed.pdf");
        assertThat(parsed.text()).isEqualTo("Native first page");
        assertThatThrownBy(() -> DocumentOcrProcessor.enrich(null, "tenant", parsed, bytes))
                .isInstanceOf(PlatformException.class);
        var calls = new AtomicInteger();
        DocumentOcrProcessor.enrich(
                (tenant, user, execution, image, mime) -> {
                    calls.incrementAndGet();
                    assertThat(tenant).isEqualTo("tenant");
                    assertThat(mime).isEqualTo("image/png");
                    assertThat(image).startsWith((byte) 137, (byte) 80, (byte) 78, (byte) 71);
                    return "recognized second page";
                },
                "tenant",
                parsed,
                bytes);
        assertThat(calls).hasValue(1);
        assertThat(parsed.text()).isEqualTo("Native first page\n\nrecognized second page");
        assertThat(parsed.getBlocks().getLast().getPage()).isEqualTo(2);
        assertThat(parsed.getWarnings()).isEmpty();
    }
}
