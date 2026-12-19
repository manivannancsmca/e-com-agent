package com.ecom.policy.ingest;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.stereotype.Component;

import com.ecom.policy.chunk.ChunkDraft;
import com.ecom.policy.config.PolicyProperties;
import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;

/**
 * Cuts sections into chunks. A section that fits in {@code chunk-tokens} stays whole, because one rule
 * per chunk is what makes retrieval precise ("Electronics: 15 days" must not be glued to "Books: 30
 * days"). Longer sections are split by Spring AI's {@link TokenTextSplitter}, which prefers to cut at the
 * end of a sentence, with a small overlap between pieces.
 */
@Component
public class PolicyChunker {

    private static final int MAX_SECTION_PATH_LENGTH = 500; // policy_chunks.section_path

    private final int chunkTokens;
    private final TokenTextSplitter splitter;
    private final Encoding tokenizer = Encodings.newLazyEncodingRegistry().getEncoding(EncodingType.CL100K_BASE);

    public PolicyChunker(PolicyProperties properties) {
        this.chunkTokens = properties.ingestion().chunkTokens();
        this.splitter = TokenTextSplitter.builder()
                .withEncodingType(EncodingType.CL100K_BASE)
                .withChunkSize(chunkTokens)
                .withChunkOverlap(properties.ingestion().chunkOverlapTokens())
                .withMinChunkSizeChars(200)
                .withKeepSeparator(true)
                .build();
    }

    public List<ChunkDraft> chunk(List<ParsedSection> sections) {
        List<ChunkDraft> chunks = new ArrayList<>();
        for (ParsedSection section : sections) {
            String path = section.sectionPath().length() > MAX_SECTION_PATH_LENGTH
                    ? section.sectionPath().substring(0, MAX_SECTION_PATH_LENGTH)
                    : section.sectionPath();
            for (String piece : split(section.text())) {
                chunks.add(new ChunkDraft(chunks.size(), path, section.pageNumber(), piece,
                        tokenizer.countTokens(piece)));
            }
        }
        return chunks;
    }

    private List<String> split(String text) {
        if (tokenizer.countTokens(text) <= chunkTokens) {
            return List.of(text);
        }
        return splitter.split(new Document(text)).stream()
                .map(Document::getText)
                .filter(Objects::nonNull)
                .filter(piece -> !piece.isBlank())
                .toList();
    }
}
