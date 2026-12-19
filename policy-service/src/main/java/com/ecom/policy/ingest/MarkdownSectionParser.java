package com.ecom.policy.ingest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Splits a Markdown document into sections at its headings ({@code #} to {@code ######}) and remembers
 * the full heading path of each section, for example {@code Refund Policy > Supervisor approval}.
 *
 * <p>Why not Spring AI's {@code MarkdownDocumentReader}? In version 2.1 it joins paragraphs without a
 * separator ("...delivery.Items must...") and keeps only the nearest heading. The joined words hurt
 * keyword search, and the lost parent headings are exactly what we show as the source reference. This
 * parser keeps the original text (paragraphs, lists, tables) unchanged.
 */
final class MarkdownSectionParser {

    /** An ATX heading: 1-6 '#', a space, the text, optional closing '#'s. */
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})\\s+(.+?)\\s*#*\\s*$");

    /** {@code [text](url)} becomes {@code text} in headings. */
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)]\\([^)]*\\)");

    private MarkdownSectionParser() {
    }

    /**
     * @param markdown      the document text
     * @param documentTitle used as the section path for text that comes before the first heading
     */
    static List<ParsedSection> parse(String markdown, String documentTitle) {
        List<ParsedSection> sections = new ArrayList<>();
        String[] headings = new String[6]; // headings[0] = current '#', headings[1] = current '##', ...
        StringBuilder body = new StringBuilder();
        String openFence = null; // "```" or "~~~" while inside a fenced code block

        for (String line : TextCleaner.clean(markdown).split("\n", -1)) {
            String trimmed = line.strip();
            if (openFence == null && (trimmed.startsWith("```") || trimmed.startsWith("~~~"))) {
                openFence = trimmed.substring(0, 3);
            } else if (openFence != null && trimmed.startsWith(openFence)) {
                openFence = null;
            } else if (openFence == null) {
                Matcher heading = HEADING.matcher(line);
                if (heading.matches()) {
                    addSection(sections, headings, body, documentTitle);
                    int level = heading.group(1).length();
                    headings[level - 1] = plainText(heading.group(2));
                    Arrays.fill(headings, level, headings.length, null); // deeper headings no longer apply
                    continue;
                }
            }
            body.append(line).append('\n');
        }
        addSection(sections, headings, body, documentTitle);
        return sections;
    }

    private static void addSection(List<ParsedSection> sections, String[] headings, StringBuilder body,
            String documentTitle) {
        String text = body.toString().strip();
        body.setLength(0);
        if (text.isEmpty()) {
            return; // a heading directly followed by a sub-heading has no text of its own
        }
        String path = Arrays.stream(headings).filter(Objects::nonNull).collect(Collectors.joining(" > "));
        sections.add(new ParsedSection(path.isEmpty() ? documentTitle : path, null, text));
    }

    private static String plainText(String headingText) {
        return LINK.matcher(headingText).replaceAll("$1").replaceAll("[*_`]", "").strip();
    }
}
