/* Responsibility: the connection to Gemini against a small fake server: what is sent, and how bad answers are handled. */
package com.smartfactory.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.ai.AiModel.FailedAttempt;
import com.smartfactory.common.FactoryCalendar;
import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class GeminiModelTest {

    private static final String GOOD = """
            {"can_answer": true, "sql": "SELECT 1", "title": "T", "chart": "NONE", "chart_label": "", "chart_value": "",
             "reason": "", "something_new": 1}""";

    private final ObjectMapper json = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private HttpServer server;
    private int status = 200;
    private String answer = "";
    private long delay;
    private String sentBody;
    private String sentPath;
    private String sentKey;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            sentBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            sentPath = exchange.getRequestURI().toString();
            sentKey = exchange.getRequestHeaders().getFirst("x-goog-api-key");
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private GeminiModel model(String key) {
        // 17:00 UTC is already the next day in the factory.
        Clock clock = Clock.fixed(Instant.parse("2026-03-01T17:00:00Z"), ZoneOffset.UTC);
        return new GeminiModel("http://localhost:" + server.getAddress().getPort(), "test-model", key, Duration.ofMillis(700),
                new AiPrompt(new FactoryCalendar(ZoneId.of("Asia/Taipei"), clock)), json);
    }

    private static String candidate(String... parts) {
        return "{\"candidates\": [{\"content\": {\"parts\": [" + String.join(",", parts) + "]}}]}";
    }

    private String part(String text) {
        return json.createObjectNode().put("text", text).toString();
    }

    @Test
    void sendsTheQuestionAndTodaysFactoryDateWithTheKeyInAHeader() throws Exception {
        answer = candidate("{\"thought\": true, \"text\": \"hmm\"}", part(GOOD));

        AiProposal proposal = model("secret-key").propose("哪台機台昨天警報最多?", null);

        assertThat(proposal.canAnswer()).isTrue();
        assertThat(proposal.sql()).isEqualTo("SELECT 1");
        assertThat(sentKey).isEqualTo("secret-key");
        assertThat(sentPath).isEqualTo("/v1beta/models/test-model:generateContent");
        JsonNode body = json.readTree(sentBody);
        assertThat(body.at("/contents/0/parts/0/text").asText()).isEqualTo("Question: 哪台機台昨天警報最多?");
        assertThat(body.at("/systemInstruction/parts/0/text").asText())
                .contains("Today is 2026-03-02, MONDAY", "Asia/Taipei", "'VIB_HIGH'").doesNotContain("{today}", "{zone}", "{alarm");
        assertThat(body.at("/generationConfig/responseMimeType").asText()).isEqualTo("application/json");
        assertThat(sentBody).doesNotContain("secret-key");
    }

    @Test
    void theSecondAttemptSaysWhatWasWrong() throws Exception {
        answer = candidate(part(GOOD));
        model("k").propose("q", new FailedAttempt("SELECT x", "The query uses a column that does not exist"));

        JsonNode contents = json.readTree(sentBody).get("contents");
        assertThat(contents).hasSize(3);
        assertThat(contents.at("/1/role").asText()).isEqualTo("model");
        assertThat(contents.at("/2/parts/0/text").asText()).contains("a column that does not exist");
    }

    @ParameterizedTest
    @CsvSource({"400, AI_UNAVAILABLE", "401, AI_UNAVAILABLE", "403, AI_UNAVAILABLE", "404, AI_UNAVAILABLE", "429, AI_BUSY",
            "500, AI_UNAVAILABLE", "503, AI_UNAVAILABLE"})
    void errorsAreExplainedWithoutGooglesAnswer(int code, String expected) {
        status = code;
        answer = "{\"error\": {\"status\": \"X\", \"message\": \"API key abc not valid\"}}";
        assertThatThrownBy(() -> model("k").propose("q", null)).isInstanceOfSatisfying(AiUnavailableException.class, e -> {
            assertThat(e.code()).isEqualTo(expected);
            assertThat(e.getMessage()).doesNotContain("abc", "Gemini", "Google");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "null", "[]", "{\"candidates\": []}",
            "{\"promptFeedback\": {\"blockReason\": \"SAFETY\"}}",
            "{\"candidates\": [{\"finishReason\": \"MAX_TOKENS\"}]}",
            "{\"candidates\": [{\"content\": {\"parts\": [{\"text\": \"SELECT 1\"}]}}]}",
            "{\"candidates\": [{\"content\": {\"parts\": [{\"text\": \"null\"}]}}]}",
            "{\"candidates\": [{\"content\": {\"parts\": [{\"text\": \"{\\\"sql\\\": \"}]}}]}"})
    void unusableAnswers(String text) {
        answer = text;
        assertThatThrownBy(() -> model("k").propose("q", null)).isInstanceOfSatisfying(AiUnavailableException.class,
                e -> assertThat(e.code()).isEqualTo("AI_NO_ANSWER"));
    }

    @Test
    void doesNotWaitForever() {
        delay = 3000;
        long start = System.nanoTime();
        assertThatThrownBy(() -> model("k").propose("q", null)).isInstanceOf(AiUnavailableException.class);
        assertThat((System.nanoTime() - start) / 1e9).isLessThan(2.5);
    }

    @Test
    void withoutAKeyItIsNotConfigured() {
        assertThat(model(" ").isConfigured()).isFalse();
        assertThat(model("k").isConfigured()).isTrue();
    }
}
