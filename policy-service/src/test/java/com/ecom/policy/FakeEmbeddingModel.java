package com.ecom.policy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.web.client.ResourceAccessException;

/**
 * Stand-in for the Ollama model so the normal test suite runs offline and gives the same answer every time.
 * Each word (lower-cased, a final "s" removed) adds 1 to one of 768 positions, so texts sharing words get
 * a positive cosine similarity and texts sharing none get 0. It knows nothing about meaning: real retrieval
 * quality is measured by {@code RetrievalEvaluationTest} against the real model.
 */
public class FakeEmbeddingModel implements EmbeddingModel {

    private static final int DIMENSIONS = 768;
    private static final Set<String> IGNORED = Set.of("the", "and", "for", "you", "your", "are", "can", "with",
            "this", "that", "from", "not", "policy");

    private volatile boolean available = true;

    /** Simulates the model server being down (connection refused). */
    public void setAvailable(boolean available) {
        this.available = available;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        requireAvailable();
        List<Embedding> embeddings = new ArrayList<>();
        for (String text : request.getInstructions()) {
            embeddings.add(new Embedding(vector(text), embeddings.size()));
        }
        return new EmbeddingResponse(embeddings);
    }

    @Override
    public float[] embed(Document document) {
        requireAvailable();
        return vector(Objects.requireNonNullElse(document.getText(), ""));
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }

    private void requireAvailable() {
        if (!available) {
            throw new ResourceAccessException("I/O error on POST request for \"http://localhost:11434/api/embed\": "
                    + "Connection refused (simulated by the test)");
        }
    }

    static float[] vector(String text) {
        String withoutTaskPrefix = text.replaceFirst("^search_(document|query): ", "");
        float[] vector = new float[DIMENSIONS];
        for (String word : withoutTaskPrefix.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.length() < 3 || IGNORED.contains(word)) {
                continue;
            }
            String stem = word.endsWith("s") ? word.substring(0, word.length() - 1) : word;
            vector[Math.floorMod(stem.hashCode(), DIMENSIONS - 1)] += 1;
        }
        double length = 0;
        for (float value : vector) {
            length += value * value;
        }
        if (length == 0) {
            vector[DIMENSIONS - 1] = 1; // no words: a fixed direction, never a zero vector (cosine undefined)
            return vector;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= (float) Math.sqrt(length);
        }
        return vector;
    }
}
