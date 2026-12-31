/*
 * Responsibility: the only code that talks to the AI provider, in the OpenAI-compatible format that Google Gemini, Kimi
 * and many others understand. Used for proposed queries (ChatModel) and for questions about documents (package rag).
 * The key travels in a header, never in the address. Errors shown to the user do not contain the provider's answer.
 */
package com.smartfactory.ai;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class AiProvider {

    private static final Logger log = LoggerFactory.getLogger(AiProvider.class);
    private static final int MAX_OUTPUT_TOKENS = 8192;
    private static final Duration RETRY_IF_WITHIN = Duration.ofSeconds(5);
    private static final Duration RETRY_AFTER = Duration.ofSeconds(1);

    private static final class Overloaded extends RuntimeException {
    }

    /** The JSON object the AI has to answer with. */
    public record AnswerFormat(String name, Map<String, Object> schema) {
    }

    private final RestClient rest;
    private final ObjectMapper json;
    private final String key;

    public AiProvider(@Value("${smartfactory.ai.model.url}") String url,
                      @Value("${smartfactory.ai.model.api-key}") String key,
                      @Value("${smartfactory.ai.model.timeout}") Duration timeout, ObjectMapper json) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(timeout);
        this.rest = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.key = key.strip();
        this.json = json;
    }

    public boolean isConfigured() {
        return StringUtils.hasText(key);
    }

    public static Map<String, Object> message(String role, String text) {
        return Map.of("role", role, "content", text);
    }

    /** @throws AiUnavailableException if there is no answer in the requested format */
    public <T> T chat(String model, List<Map<String, Object>> conversation, AnswerFormat format, Class<T> type) {
        JsonNode answer = post("/chat/completions", Map.of("model", model, "messages", conversation,
                "max_tokens", MAX_OUTPUT_TOKENS, "response_format", Map.of("type", "json_schema",
                        "json_schema", Map.of("name", format.name(), "strict", true, "schema", format.schema()))));
        String text = answer == null ? "" : answer.at("/choices/0/message/content").asText();   // JSON inside the JSON
        try {
            T result = text.isBlank() ? null : json.readValue(text, type);
            if (result != null) {
                return result;
            }
        } catch (JsonProcessingException e) {
            log.debug("Not the requested format", e);
        }
        log.warn("The AI gave no usable answer: finish reason '{}'",
                answer == null ? "" : answer.at("/choices/0/finish_reason").asText().replaceAll("[^A-Za-z_]", ""));
        throw new AiUnavailableException("AI_NO_ANSWER", "The AI gave no usable answer; try to ask differently");
    }

    /** Free models are often overloaded for a moment (503). One quick second try hides most of that from the user. */
    public JsonNode post(String path, Map<String, Object> request) {
        long start = System.nanoTime();
        try {
            return send(path, request);
        } catch (Overloaded e) {
            if (System.nanoTime() - start > RETRY_IF_WITHIN.toNanos()) {
                throw unavailable();        // the user has waited long enough
            }
        }
        try {
            Thread.sleep(RETRY_AFTER);
            return send(path, request);
        } catch (Overloaded e) {
            throw unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private JsonNode send(String path, Map<String, Object> request) {
        try {
            return rest.post().uri(path)
                    .headers(headers -> headers.setBearerAuth(key))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (sent, response) -> {
                        throw refusal(response.getStatusCode().value());
                    })
                    .body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn("The AI provider could not be reached: {}", e.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private static RuntimeException refusal(int status) {
        log.warn("The AI provider answered HTTP {}", status);
        if (status == 503) {
            return new Overloaded();
        }
        return status == 429
                ? new AiUnavailableException("AI_BUSY", "The AI's free limit is used up for now; try again in a few minutes or tomorrow")
                : unavailable();
    }

    private static AiUnavailableException unavailable() {
        return new AiUnavailableException("AI_UNAVAILABLE", "The AI cannot be reached right now; try again later");
    }
}
