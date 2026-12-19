package com.ecom.policy.ingest;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.stereotype.Component;

import com.ecom.policy.config.PolicyProperties;
import com.ecom.policy.document.SourceFormat;

/** Turns an uploaded file into sections of text, whatever its format. */
@Component
public class PolicyDocumentParser {

    private final int maxPdfPages;

    public PolicyDocumentParser(PolicyProperties properties) {
        this.maxPdfPages = properties.ingestion().maxPdfPages();
    }

    /** @param pageCount number of pages (PDF only, otherwise null) */
    public record ParsedDocument(List<ParsedSection> sections, Integer pageCount) {
    }

    public ParsedDocument parse(byte[] content, SourceFormat format, String filename, String documentTitle) {
        return switch (format) {
            case MARKDOWN -> new ParsedDocument(
                    MarkdownSectionParser.parse(new String(content, StandardCharsets.UTF_8), documentTitle), null);
            case PDF -> {
                PdfSectionParser.ParsedPdf pdf = PdfSectionParser.parse(content, filename, documentTitle, maxPdfPages);
                yield new ParsedDocument(pdf.sections(), pdf.pageCount());
            }
        };
    }
}
