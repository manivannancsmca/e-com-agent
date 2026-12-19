package com.ecom.policy.ingest;

/**
 * Text under one heading of a document, before it is cut into chunks.
 *
 * @param sectionPath headings from the top of the document down to this text, joined with {@code " > "}
 * @param pageNumber  PDF page the text is on; null for Markdown
 * @param text        the section's text without its heading
 */
public record ParsedSection(String sectionPath, Integer pageNumber, String text) {
}
