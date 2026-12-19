package com.ecom.policy.embedding;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Component;

import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.policy.chunk.ChunkDraft;
import com.ecom.policy.config.PolicyProperties;

/**
 * Turns text into vectors with the configured Spring AI {@link EmbeddingModel} (Ollama in this project).
 *
 * <p>Two details matter for retrieval quality:
 * <ul>
 *   <li>Every chunk is embedded together with its document title and section path. A chunk that only
 *       says "15 days from delivery" is then still recognisably about electronics returns.</li>
 *   <li>nomic-embed-text is trained with task prefixes ({@code search_document:} for stored text,
 *       {@code search_query:} for questions); they come from configuration.</li>
 * </ul>
 * If the model cannot be reached the caller gets 503, never a half-saved document or a guessed answer.
 */
@Component
public class PolicyEmbedder {

    private final EmbeddingModel embeddingModel;
    private final PolicyProperties.Embedding settings;

    public PolicyEmbedder(EmbeddingModel embeddingModel, PolicyProperties properties) {
        this.embeddingModel = embeddingModel;
        this.settings = properties.embedding();
    }

    public String modelName() {
        return settings.modelName();
    }

    /** One vector per chunk, in the same order, as pgvector literals. */
    public List<String> embedChunks(String documentTitle, List<ChunkDraft> chunks) {
        List<String> inputs = chunks.stream()
                .map(chunk -> settings.documentPrefix() + contextHeader(documentTitle, chunk.sectionPath())
                        + "\n\n" + chunk.content())
                .toList();
        List<String> vectors = new ArrayList<>(inputs.size());
        for (int from = 0; from < inputs.size(); from += settings.batchSize()) {
            List<String> batch = inputs.subList(from, Math.min(from + settings.batchSize(), inputs.size()));
            List<float[]> embeddings = callModel(() -> embeddingModel.embed(batch));
            if (embeddings.size() != batch.size()) {
                throw new IllegalStateException("The embedding model returned " + embeddings.size()
                        + " vectors for " + batch.size() + " texts");
            }
            embeddings.forEach(vector -> vectors.add(toVectorLiteral(vector)));
        }
        return vectors;
    }

    /** The question's vector, as a pgvector literal. */
    public String embedQuery(String question) {
        return toVectorLiteral(embedQueryAsNumbers(question));
    }

    /** The question's vector as plain numbers, the form the Qdrant client takes. */
    public float[] embedQueryAsNumbers(String question) {
        return callModel(() -> embeddingModel.embed(settings.queryPrefix() + question));
    }

    /** "Return Policy > Return window" already names the document; otherwise put the title first. */
    static String contextHeader(String documentTitle, String sectionPath) {
        return sectionPath.startsWith(documentTitle) ? sectionPath : documentTitle + " > " + sectionPath;
    }

    /** pgvector's text format: {@code [0.12,-0.5,...]}. */
    private String toVectorLiteral(float[] vector) {
        if (vector.length != settings.dimensions()) {
            // A configuration mistake (another model), not a temporary failure: fail loudly.
            throw new IllegalStateException("The embedding model '" + settings.modelName() + "' returned "
                    + vector.length + " dimensions, but policy_chunks.embedding stores " + settings.dimensions());
        }
        StringBuilder literal = new StringBuilder(vector.length * 12).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                literal.append(',');
            }
            literal.append(vector[i]);
        }
        return literal.append(']').toString();
    }

    private static <T> T callModel(Supplier<T> call) {
        try {
            return call.get();
        } catch (RuntimeException e) {
            throw new DownstreamServiceException("embedding-model",
                    "The policy embedding model is unavailable; try again later.", e);
        }
    }
}
