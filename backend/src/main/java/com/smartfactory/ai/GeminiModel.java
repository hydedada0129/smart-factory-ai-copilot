/*
 * Responsibility: asks Google Gemini for a query. The key travels in a header, never in the address, so it cannot end
 * up in a log. Errors shown to the user do not contain Google's answer.
 */
package com.smartfactory.ai;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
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
public class GeminiModel implements AiModel {

    private static final Logger log = LoggerFactory.getLogger(GeminiModel.class);
    private static final int MAX_OUTPUT_TOKENS = 8192;

    private static final Map<String, Object> ANSWER_FORMAT = Map.of(
            "type", "object",
            "properties", Map.of(
                    "can_answer", Map.of("type", "boolean"),
                    "sql", Map.of("type", "string"),
                    "title", Map.of("type", "string"),
                    "chart", Map.of("type", "string", "enum", List.of("NONE", "BAR", "LINE")),
                    "chart_label", Map.of("type", "string"),
                    "chart_value", Map.of("type", "string"),
                    "reason", Map.of("type", "string")),
            "required", List.of("can_answer", "sql", "title", "chart", "chart_label", "chart_value", "reason"));

    private final RestClient rest;
    private final ObjectMapper json;
    private final AiPrompt prompt;
    private final String model;
    private final String key;

    public GeminiModel(@Value("${smartfactory.ai.gemini.url}") String url,
                       @Value("${smartfactory.ai.gemini.model}") String model,
                       @Value("${smartfactory.ai.gemini.api-key}") String key,
                       @Value("${smartfactory.ai.gemini.timeout}") Duration timeout,
                       AiPrompt prompt, ObjectMapper json) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(timeout);
        this.rest = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.model = model;
        this.key = key.strip();
        this.prompt = prompt;
        this.json = json;
    }

    @Override
    public boolean isConfigured() {
        return StringUtils.hasText(key);
    }

    @Override
    public String name() {
        return model;
    }

    @Override
    public AiProposal propose(String question, FailedAttempt failed) {
        JsonNode answer;
        try {
            answer = rest.post().uri("/v1beta/models/{model}:generateContent", model)
                    .header("x-goog-api-key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request(question, failed))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw refusal(response.getStatusCode().value(), response.getBody().readAllBytes());
                    })
                    .body(JsonNode.class);
        } catch (RestClientException e) {
            log.warn("Gemini call failed: {}", e.getClass().getSimpleName());
            throw unavailable();
        }
        return read(answer);
    }

    private Map<String, Object> request(String question, FailedAttempt failed) {
        List<Object> conversation = new ArrayList<>();
        conversation.add(message("user", "Question: " + question));
        if (failed != null) {
            conversation.add(message("model", "SQL: " + failed.sql()));
            conversation.add(message("user", "That query did not work: " + failed.problem()
                    + ". Answer the same question with a corrected query."));
        }
        return Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", prompt.instructions()))),
                "contents", conversation,
                "generationConfig", Map.of(
                        "responseMimeType", "application/json",
                        "responseJsonSchema", ANSWER_FORMAT,
                        "maxOutputTokens", MAX_OUTPUT_TOKENS));
    }

    private static Map<String, Object> message(String role, String text) {
        return Map.of("role", role, "parts", List.of(Map.of("text", text)));
    }

    /** The answer is JSON inside JSON; parts marked as "thought" are not part of it. */
    private AiProposal read(JsonNode answer) {
        StringBuilder text = new StringBuilder();
        if (answer != null) {
            for (JsonNode part : answer.at("/candidates/0/content/parts")) {
                if (!part.path("thought").asBoolean()) {
                    text.append(part.path("text").asText());
                }
            }
        }
        try {
            AiProposal proposal = text.isEmpty() ? null : json.readValue(text.toString(), AiProposal.class);
            if (proposal != null) {
                return proposal;
            }
        } catch (JsonProcessingException e) {
            log.debug("Not the requested format", e);
        }
        log.warn("Gemini gave no usable answer: finish reason '{}', block reason '{}'",
                answer == null ? "" : answer.at("/candidates/0/finishReason").asText(),
                answer == null ? "" : answer.at("/promptFeedback/blockReason").asText());
        throw new AiUnavailableException("AI_NO_ANSWER", "The AI gave no usable answer; try to ask differently");
    }

    private AiUnavailableException refusal(int status, byte[] body) {
        String state = "";
        try {
            state = json.readTree(body).at("/error/status").asText();
        } catch (IOException e) {
            log.debug("Gemini error body is not JSON", e);
        }
        log.warn("Gemini answered HTTP {} {}", status, state.replaceAll("[^A-Z_]", ""));
        return status == 429
                ? new AiUnavailableException("AI_BUSY", "The AI's free limit is used up for now; try again in a few minutes or tomorrow")
                : unavailable();
    }

    private static AiUnavailableException unavailable() {
        return new AiUnavailableException("AI_UNAVAILABLE", "The AI cannot be reached right now; try again later");
    }
}
