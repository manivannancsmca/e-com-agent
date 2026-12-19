package com.ecom.policy.ingest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.core.io.ByteArrayResource;

import com.ecom.common.exception.InvalidRequestException;

/**
 * Reads a PDF page by page with Spring AI's {@link PagePdfDocumentReader} and splits the text into
 * sections at numbered headings such as {@code 2. Coverage} or {@code 2.1 What is covered}.
 *
 * <p>PDFs have no reliable heading markup, so this is a heuristic: a line is a heading when it starts with
 * a section number, then a capital letter, and is short and does not end like a sentence. Sections never
 * span a page break, so every chunk's page number is exact. Scanned PDFs (pictures of text) have no text
 * to extract and are rejected by the caller.
 */
final class PdfSectionParser {

    private static final Pattern NUMBERED_HEADING =
            Pattern.compile("^(\\d{1,2}(?:\\.\\d{1,2})*)\\.?\\s+(\\p{Lu}[^.!?:;]{1,80})$");

    private PdfSectionParser() {
    }

    record PageText(int pageNumber, String text) {
    }

    record ParsedPdf(List<ParsedSection> sections, int pageCount) {
    }

    static ParsedPdf parse(byte[] content, String filename, String documentTitle, int maxPages) {
        int pageCount = countPages(content);
        if (pageCount > maxPages) {
            throw new InvalidRequestException("TOO_MANY_PAGES",
                    "The PDF has " + pageCount + " pages; at most " + maxPages + " are accepted.");
        }
        List<Document> pages;
        try {
            ByteArrayResource resource = new ByteArrayResource(content) {
                @Override
                public String getFilename() {
                    return filename;
                }
            };
            pages = new PagePdfDocumentReader(resource, PdfDocumentReaderConfig.defaultConfig()).get();
        } catch (RuntimeException e) {
            throw new InvalidRequestException("UNREADABLE_PDF", "The PDF could not be read; it may be damaged.");
        }
        List<PageText> pageTexts = pages.stream()
                .map(page -> new PageText(
                        ((Number) page.getMetadata().get(PagePdfDocumentReader.METADATA_START_PAGE_NUMBER)).intValue(),
                        TextCleaner.clean(Objects.requireNonNullElse(page.getText(), ""))))
                .toList();
        return new ParsedPdf(sections(pageTexts, documentTitle), pageCount);
    }

    /** Checks the PDF can be opened without a password and counts its pages, before reading any text. */
    private static int countPages(byte[] content) {
        try (PDDocument pdf = Loader.loadPDF(content)) {
            if (pdf.isEncrypted()) {
                throw encrypted();
            }
            return pdf.getNumberOfPages();
        } catch (InvalidPasswordException e) {
            throw encrypted();
        } catch (IOException e) {
            throw new InvalidRequestException("UNREADABLE_PDF", "The PDF could not be read; it may be damaged.");
        }
    }

    /** Package-private so the heading rules can be unit tested without building PDF files. */
    static List<ParsedSection> sections(List<PageText> pages, String documentTitle) {
        List<ParsedSection> sections = new ArrayList<>();
        List<String> headings = new ArrayList<>(); // headings.get(0) = current "2.", get(1) = current "2.1", ...
        for (PageText page : pages) {
            StringBuilder body = new StringBuilder();
            for (String rawLine : page.text().split("\n")) {
                // The layout-preserving reader pads lines with spaces; collapse them.
                String line = rawLine.strip().replaceAll("\\s{2,}", " ");
                if (line.isEmpty()) {
                    continue;
                }
                Matcher heading = NUMBERED_HEADING.matcher(line);
                if (heading.matches()) {
                    addSection(sections, headings, body, page.pageNumber(), documentTitle);
                    int depth = heading.group(1).split("\\.").length;
                    while (headings.size() >= depth) {
                        headings.removeLast();
                    }
                    headings.add(line);
                    continue;
                }
                body.append(line).append('\n');
            }
            addSection(sections, headings, body, page.pageNumber(), documentTitle);
        }
        return sections;
    }

    private static void addSection(List<ParsedSection> sections, List<String> headings, StringBuilder body,
            int pageNumber, String documentTitle) {
        String text = body.toString().strip();
        body.setLength(0);
        if (text.isEmpty()) {
            return;
        }
        String path = headings.isEmpty() ? documentTitle : documentTitle + " > " + String.join(" > ", headings);
        sections.add(new ParsedSection(path, pageNumber, text));
    }

    private static InvalidRequestException encrypted() {
        return new InvalidRequestException("ENCRYPTED_PDF", "Password-protected or encrypted PDFs are not supported.");
    }
}
