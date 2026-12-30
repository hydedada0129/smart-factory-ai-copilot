/*
 * Responsibility: asks an AI provider for a query, using the "chat completions" format that Google Gemini, Kimi and
 * many others understand. The provider is chosen by address, model name and key (application.yml). The key travels in
 * a header, never in the address. Errors shown to the user do not contain the provider's answer.
 */
package com.smartfactory.ai;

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
public class ChatModel implements AiModel {

    private static final Logger log = LoggerFactory.getLogger(ChatModel.class);
    private static final int MAX_OUTPUT_TOKENS = 8192;
    private static final Duration RETRY_IF_WITHIN = Duration.ofSeconds(5);
    private static final Duration RETRY_AFTER = Duration.ofSeconds(1);

    private static final class Overloaded extends RuntimeException {
    }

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
            "additionalProperties", false,
            "required", List.of("can_answer", "sql", "title", "chart", "chart_label", "chart_value", "reason"));

    private final RestClient rest;
    private final ObjectMapper json;
    private final AiPrompt prompt;
    private final String model;
    private final String key;

    public ChatModel(@Value("${smartfactory.ai.model.url}") String url,
                       @Value("${smartfactory.ai.model.name}") String model,
                       @Value("${smartfactory.ai.model.api-key}") String key,
                       @Value("${smartfactory.ai.model.timeout}") Duration timeout,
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

    /** Free models are often overloaded for a moment (503). One quick second try hides most of that from the user. */
    @Override
    public AiProposal propose(String question, FailedAttempt failed) {
        Map<String, Object> request = request(question, failed);
        long start = System.nanoTime();
        try {
            return read(send(request));
        } catch (Overloaded e) {
            if (System.nanoTime() - start > RETRY_IF_WITHIN.toNanos()) {
                throw unavailable();        // the user has waited long enough
            }
        }
        try {
            Thread.sleep(RETRY_AFTER);
            return read(send(request));
        } catch (Overloaded e) {
            throw unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private JsonNode send(Map<String, Object> request) {
        try {
            return rest.post().uri("/chat/completions")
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

    private Map<String, Object> request(String question, FailedAttempt failed) {
        List<Object> conversation = new ArrayList<>();
        conversation.add(message("system", prompt.instructions()));
        conversation.add(message("user", "Question: " + question));
        if (failed != null) {
            conversation.add(message("assistant", "SQL: " + failed.sql()));
            conversation.add(message("user", "That query did not work: " + failed.problem()
                    + ". Answer the same question with a corrected query."));
        }
        return Map.of("model", model, "messages", conversation, "max_tokens", MAX_OUTPUT_TOKENS,
                "response_format", Map.of("type", "json_schema",
                        "json_schema", Map.of("name", "query_proposal", "strict", true, "schema", ANSWER_FORMAT)));
    }

    private static Map<String, Object> message(String role, String text) {
        return Map.of("role", role, "content", text);
    }

    /** The proposal is JSON inside the JSON answer. */
    private AiProposal read(JsonNode answer) {
        String text = answer == null ? "" : answer.at("/choices/0/message/content").asText();
        try {
            AiProposal proposal = text.isBlank() ? null : json.readValue(text, AiProposal.class);
            if (proposal != null) {
                return proposal;
            }
        } catch (JsonProcessingException e) {
            log.debug("Not the requested format", e);
        }
        log.warn("The AI gave no usable answer: finish reason '{}'",
                answer == null ? "" : answer.at("/choices/0/finish_reason").asText().replaceAll("[^A-Za-z_]", ""));
        throw new AiUnavailableException("AI_NO_ANSWER", "The AI gave no usable answer; try to ask differently");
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
