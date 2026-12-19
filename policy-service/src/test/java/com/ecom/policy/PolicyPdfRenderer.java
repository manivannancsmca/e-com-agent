package com.ecom.policy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * Renders simple text into a real PDF with PDFBox, for tests and for the sample warranty policy.
 * Line format: {@code TITLE text}, {@code HEADING text}, {@code PAGEBREAK}, or a plain paragraph.
 *
 * <p>Regenerate {@code sample-data/policies/warranty-policy.pdf} from its source with:
 * <pre>
 * mvn -q -pl policy-service test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt
 * java -cp "policy-service/target/test-classes;$(cat policy-service/target/cp.txt)" com.ecom.policy.PolicyPdfRenderer \
 *      sample-data/policies/pdf-source/warranty-policy.txt sample-data/policies/warranty-policy.pdf
 * </pre>
 * (use {@code :} instead of {@code ;} as the classpath separator outside Windows).
 */
public final class PolicyPdfRenderer {

    private static final float MARGIN = 72;
    private static final float WIDTH = PDRectangle.LETTER.getWidth() - 2 * MARGIN;

    private PolicyPdfRenderer() {
    }

    public static void main(String[] args) throws IOException {
        List<String> lines = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
        Files.write(Path.of(args[1]), render(lines));
    }

    public static byte[] render(List<String> lines) throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            Writer writer = new Writer(pdf);
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                if (line.equals("PAGEBREAK")) {
                    writer.newPage();
                } else if (line.startsWith("TITLE ")) {
                    writer.paragraph(line.substring(6), bold, 18, 10);
                } else if (line.startsWith("HEADING ")) {
                    writer.paragraph(line.substring(8), bold, 13, 6);
                } else {
                    writer.paragraph(line, regular, 11, 8);
                }
            }
            writer.close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            pdf.save(out);
            return out.toByteArray();
        }
    }

    /** Writes wrapped lines top to bottom, starting a new page when the current one is full. */
    private static final class Writer {
        private final PDDocument pdf;
        private PDPageContentStream content;
        private float y;

        Writer(PDDocument pdf) throws IOException {
            this.pdf = pdf;
            newPage();
        }

        void newPage() throws IOException {
            close();
            PDPage page = new PDPage(PDRectangle.LETTER);
            pdf.addPage(page);
            content = new PDPageContentStream(pdf, page);
            y = PDRectangle.LETTER.getHeight() - MARGIN;
        }

        void paragraph(String text, PDFont font, float size, float spaceAfter) throws IOException {
            for (String line : wrap(text, font, size)) {
                if (y < MARGIN) {
                    newPage();
                }
                content.beginText();
                content.setFont(font, size);
                content.newLineAtOffset(MARGIN, y);
                content.showText(line);
                content.endText();
                y -= size * 1.4f;
            }
            y -= spaceAfter;
        }

        void close() throws IOException {
            if (content != null) {
                content.close();
                content = null;
            }
        }

        private static List<String> wrap(String text, PDFont font, float size) throws IOException {
            List<String> lines = new ArrayList<>();
            StringBuilder line = new StringBuilder();
            for (String word : text.split(" ")) {
                String candidate = line.isEmpty() ? word : line + " " + word;
                if (font.getStringWidth(candidate) / 1000 * size > WIDTH && !line.isEmpty()) {
                    lines.add(line.toString());
                    line = new StringBuilder(word);
                } else {
                    line = new StringBuilder(candidate);
                }
            }
            lines.add(line.toString());
            return lines;
        }
    }
}
