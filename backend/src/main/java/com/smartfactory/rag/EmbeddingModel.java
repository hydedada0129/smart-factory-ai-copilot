/*
 * Responsibility: turns text into vectors whose distance shows how close two texts are in meaning. The prefixes are the
 * ones Google documents for finding the passage that answers a question; both sides must keep using the same ones.
 */
package com.smartfactory.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartfactory.ai.AiProvider;
import com.smartfactory.ai.AiUnavailableException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EmbeddingModel {

    /** The size of document_chunks.embedding. */
    static final int DIMENSIONS = 768;

    private final AiProvider provider;
    private final String model;

    public EmbeddingModel(AiProvider provider, @Value("${smartfactory.ai.model.embedding-name}") String model) {
        this.provider = provider;
        this.model = model;
    }

    /** One vector per section, in the same order. */
    public List<float[]> ofDocument(String fileName, List<String> chunks) {
        return embed(chunks.stream().map(chunk -> "title: " + fileName + " | text: " + chunk).toList());
    }

    public float[] ofQuestion(String question) {
        return embed(List.of("task: question answering | query: " + question)).getFirst();
    }

    private List<float[]> embed(List<String> texts) {
        JsonNode answer = provider.post("/embeddings", Map.of("model", model, "input", texts, "dimensions", DIMENSIONS));
        JsonNode data = answer == null ? null : answer.get("data");
        if (data == null || data.size() != texts.size()) {
            throw unusable();
        }
        List<float[]> vectors = new ArrayList<>();
        for (JsonNode item : data) {
            JsonNode numbers = item.path("embedding");
            if (numbers.size() != DIMENSIONS) {
                throw unusable();
            }
            float[] vector = new float[DIMENSIONS];
            for (int i = 0; i < DIMENSIONS; i++) {
                vector[i] = numbers.get(i).floatValue();
            }
            vectors.add(vector);
        }
        return vectors;
    }

    private static AiUnavailableException unusable() {
        return new AiUnavailableException("AI_NO_ANSWER", "The AI gave no usable answer; try again later");
    }
}
