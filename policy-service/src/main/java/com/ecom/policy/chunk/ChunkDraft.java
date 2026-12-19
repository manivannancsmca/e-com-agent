package com.ecom.policy.chunk;

/**
 * A piece of a document, ready to be embedded and stored.
 *
 * @param chunkIndex  position in the document, starting at 0
 * @param sectionPath headings above the text, for example {@code Return Policy > Return window}; shown to
 *                    callers as the source reference
 * @param pageNumber  page the text starts on (PDF only, otherwise null)
 * @param content     the text itself
 * @param tokenCount  approximate size in tokens
 */
public record ChunkDraft(int chunkIndex, String sectionPath, Integer pageNumber, String content, int tokenCount) {
}
