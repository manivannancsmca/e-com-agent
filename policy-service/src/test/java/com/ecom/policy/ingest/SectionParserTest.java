package com.ecom.policy.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.ecom.common.exception.InvalidRequestException;
import com.ecom.policy.document.SourceFormat;

class SectionParserTest {

    @Test
    void markdownSectionsKeepTheirFullHeadingPath() {
        String markdown = """
                Intro before any heading.

                # Return Policy
                Applies to everything.

                ## Return window
                30 days from delivery.

                ### Electronics
                15 days.

                ## How to start a **return**
                Contact [support](https://example.com).
                """;

        List<ParsedSection> sections = MarkdownSectionParser.parse(markdown, "Doc Title");

        assertThat(sections).extracting(ParsedSection::sectionPath).containsExactly(
                "Doc Title",
                "Return Policy",
                "Return Policy > Return window",
                "Return Policy > Return window > Electronics",
                "Return Policy > How to start a return");
        assertThat(sections.get(3).text()).isEqualTo("15 days.");
        assertThat(sections.get(4).text()).isEqualTo("Contact [support](https://example.com).");
        assertThat(sections).allMatch(section -> section.pageNumber() == null);
    }

    @Test
    void hashLinesInsideCodeBlocksAreNotHeadings() {
        String markdown = """
                # Guide
                ```
                # not a heading
                ```
                Text after the code.
                """;

        List<ParsedSection> sections = MarkdownSectionParser.parse(markdown, "Guide");

        assertThat(sections).hasSize(1);
        assertThat(sections.getFirst().text()).contains("# not a heading").contains("Text after the code.");
    }

    @Test
    void pdfTextIsSplitAtNumberedHeadingsAndNeverAcrossPages() {
        List<PdfSectionParser.PageText> pages = List.of(
                new PdfSectionParser.PageText(1, """
                        Warranty Policy
                        1. Warranty period
                        Electronics carry a   limited warranty of 12 months.
                        2. What is not covered
                        Accidental damage.
                        """),
                new PdfSectionParser.PageText(2, """
                        Liquid damage.
                        2.1 Batteries
                        Batteries are covered for 6 months.
                        1. Keep your receipt.
                        """));

        List<ParsedSection> sections = PdfSectionParser.sections(pages, "Warranty Policy");

        assertThat(sections).extracting(ParsedSection::sectionPath, ParsedSection::pageNumber).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Warranty Policy", 1),
                org.assertj.core.groups.Tuple.tuple("Warranty Policy > 1. Warranty period", 1),
                org.assertj.core.groups.Tuple.tuple("Warranty Policy > 2. What is not covered", 1),
                org.assertj.core.groups.Tuple.tuple("Warranty Policy > 2. What is not covered", 2),
                org.assertj.core.groups.Tuple.tuple("Warranty Policy > 2. What is not covered > 2.1 Batteries", 2));
        // Padding from the layout-preserving reader is collapsed.
        assertThat(sections.get(1).text()).isEqualTo("Electronics carry a limited warranty of 12 months.");
        // A numbered sentence ending with a full stop is body text, not a heading.
        assertThat(sections.get(4).text()).endsWith("1. Keep your receipt.");
    }

    @Test
    void formatIsDecidedByContentNotByTheClaimedType() {
        byte[] pdf = "%PDF-1.7 rest".getBytes(StandardCharsets.US_ASCII);
        byte[] markdown = "# Title".getBytes(StandardCharsets.UTF_8);

        assertThat(DocumentFormatDetector.detect("policy.pdf", pdf)).isEqualTo(SourceFormat.PDF);
        assertThat(DocumentFormatDetector.detect("policy.MD", markdown)).isEqualTo(SourceFormat.MARKDOWN);
        assertRejected("policy.md", pdf);                                   // PDF renamed to .md
        assertRejected("policy.pdf", markdown);                             // text renamed to .pdf
        assertRejected("image.png", new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        assertRejected("notes.md", new byte[] {(byte) 0xC3, (byte) 0x28});  // not valid UTF-8
    }

    @Test
    void uploadedFileNamesAreReducedToASafeName() {
        assertThat(IngestionService.safeFilename("C:\\Users\\me\\Return Policy (v2).md"))
                .isEqualTo("Return_Policy__v2_.md");
        assertThat(IngestionService.safeFilename("../../etc/passwd")).isEqualTo("passwd");
        assertThat(IngestionService.safeFilename("..")).isEqualTo("document");
        assertThat(IngestionService.safeFilename(null)).isEqualTo("document");
    }

    private static void assertRejected(String filename, byte[] content) {
        assertThatThrownBy(() -> DocumentFormatDetector.detect(filename, content))
                .isInstanceOf(InvalidRequestException.class)
                .extracting("code").isEqualTo("UNSUPPORTED_DOCUMENT_TYPE");
    }
}
