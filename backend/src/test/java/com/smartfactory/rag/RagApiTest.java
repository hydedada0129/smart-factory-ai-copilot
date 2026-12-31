/*
 * Responsibility: the document endpoints with a fake AI and the real database: roles, stored sections, order of the search,
 * the fixed sentence, limits and audit entries. Every test is rolled back. scripts/rag.py check asks the real AI.
 */
package com.smartfactory.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.ai.AiProvider;
import com.smartfactory.ai.AiUnavailableException;
import com.smartfactory.auth.SessionTokens;
import com.smartfactory.auth.UserRepository;
import com.smartfactory.common.RateLimiter;
import com.smartfactory.rag.AnswerModel.Draft;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "smartfactory.demo.enabled=true")
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class RagApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private UserRepository users;
    @Autowired
    private SessionTokens tokens;
    @Autowired
    private RateLimiter limiter;
    @Autowired
    private DocumentRepository documents;
    @MockitoBean
    private AiProvider provider;
    @MockitoBean
    private EmbeddingModel embeddings;
    @MockitoBean
    private AnswerModel model;

    @BeforeEach
    void reset() {
        for (String user : new String[] {"viewer", "engineer", "admin"}) {
            limiter.forget("rag:" + id(user));
            limiter.forget("rag-import:" + id(user));
        }
        when(provider.isConfigured()).thenReturn(true);
        when(embeddings.ofQuestion(anyString())).thenReturn(vector(1, 0));
        when(embeddings.ofDocument(anyString(), anyList())).thenAnswer(call ->
                Collections.nCopies(call.<List<String>>getArgument(1).size(), vector(1, 0)));
        when(model.answer(anyString(), anyList())).thenReturn(new Draft(true, "Every 90 days.", List.of(1)));
    }

    private long id(String user) {
        return users.findByUsername(user).orElseThrow().user().id();
    }

    /** Points in the plane of two unused-looking dimensions, so the angle to (1, 0) is easy to see. */
    private static float[] vector(float x, float y) {
        float[] v = new float[EmbeddingModel.DIMENSIONS];
        v[700] = x;
        v[701] = y;
        return v;
    }

    private Cookie session(String user) {
        var account = users.findByUsername(user).orElseThrow();
        return new Cookie("__Host-session", tokens.start(account.user().id(), account.tokenVersion()).value());
    }

    private MockHttpServletResponse upload(String user, String name, byte[] content) throws Exception {
        return mvc.perform(multipart("/api/rag/documents").file(new MockMultipartFile("file", name, "text/plain", content))
                .secure(true).cookie(session(user), new Cookie("__Host-XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse ask(String user, String question) throws Exception {
        return mvc.perform(post("/api/rag/ask").secure(true).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Collections.singletonMap("question", question)))
                .cookie(session(user), new Cookie("__Host-XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t"))
                .andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private void assertError(MockHttpServletResponse response, int status, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(body(response).get("error").asText()).isEqualTo(code);
    }

    private static byte[] text(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** "user action outcome details" of the newest entry about documents. */
    private String lastAudit() {
        return jdbc.sql("""
                SELECT concat_ws(' ', u.username, a.action, a.outcome, a.target_type, a.details)
                FROM audit_logs a JOIN users u ON u.id = a.user_id
                WHERE a.action LIKE 'RAG%' ORDER BY a.id DESC LIMIT 1
                """).query(String.class).single();
    }

    @Test
    void anAdminImportsAManualAndEveryRoleCanAskAboutIt() throws Exception {
        byte[] manual = text("Change the pump oil every 90 days. ".repeat(150));
        MockHttpServletResponse stored = upload("admin", "../secret/pump.md", manual);
        assertThat(stored.getStatus()).isEqualTo(201);
        assertThat(body(stored).get("fileName").asText()).isEqualTo("pump.md");
        int count = body(stored).get("chunkCount").asInt();
        long document = body(stored).get("id").asLong();
        assertThat(jdbc.sql("SELECT chunk_index FROM document_chunks WHERE document_id = :d ORDER BY id")
                .param("d", document).query(Integer.class).list()).hasSize(count).startsWith(1, 2, 3);
        assertThat(lastAudit()).startsWith("admin RAG_IMPORT SUCCESS DOCUMENT").contains("pump.md", "\"chunks\": " + count);

        for (String user : new String[] {"viewer", "engineer", "admin"}) {
            JsonNode answer = body(ask(user, " How often? "));
            assertThat(answer.get("answered").asBoolean()).isTrue();
            assertThat(answer.get("answer").asText()).isEqualTo("Every 90 days.");
            assertThat(answer.at("/citations/0/document").asText()).isEqualTo("pump.md");
            assertThat(answer.at("/citations/0/chunk").asInt()).isEqualTo(1);
            assertThat(lastAudit()).startsWith(user + " RAG_ASK SUCCESS").contains("How often?", "pump.md #1");
        }
        assertError(upload("admin", "other-name.md", manual), 409, "FILE_ALREADY_IMPORTED");
    }

    @Test
    void onlyAdminsImportAndOnlyUsersAsk() throws Exception {
        assertThat(upload("viewer", "a.md", text("x")).getStatus()).isEqualTo(403);
        assertThat(upload("engineer", "a.md", text("x")).getStatus()).isEqualTo(403);
        assertThat(mvc.perform(post("/api/rag/ask").secure(true).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"q\"}").cookie(new Cookie("__Host-XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        verify(embeddings, never()).ofDocument(anyString(), anyList());
    }

    @Test
    void theFiveClosestSectionsComeFirst() throws Exception {
        List<float[]> vectors = List.of(vector(0, 1), vector(1, 1), vector(-1, 0), vector(5, 0.1f), vector(1, 3), vector(1, 0.5f));
        documents.save("order.md", UUID.randomUUID().toString().replace("-", "").repeat(2), id("admin"),
                List.of("90 degrees", "45", "180", "1", "72", "27"), vectors);

        assertThat(documents.closest(vector(1, 0), RagService.SECTIONS)).extracting(FoundChunk::content)
                .as("by angle, not by length").containsExactly("1", "27", "45", "72", "90 degrees");

        ask("viewer", "q");
        ArgumentCaptor<List<FoundChunk>> sent = ArgumentCaptor.captor();
        verify(model).answer(eq("q"), sent.capture());
        assertThat(sent.getValue()).extracting(FoundChunk::index).containsExactly(4, 6, 2, 5, 1);
    }

    @Test
    void whatTheDocumentsDoNotSayGetsTheFixedSentence() throws Exception {
        upload("admin", "a.md", text("Oil"));
        when(model.answer(anyString(), anyList())).thenReturn(new Draft(false, "I think it is Paris", List.of()));
        assertThat(ask("viewer", "Capital of France?").getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo("{\"answered\":false,\"answer\":\"文件中沒有相關資訊\",\"citations\":[]}");
        assertThat(lastAudit()).contains("\"answered\": false");
    }

    @Test
    void withoutDocumentsTheAiIsNotAsked() throws Exception {
        if (!documents.isEmpty()) {
            return;     // a developer's own documents are not touched
        }
        assertThat(body(ask("viewer", "q")).get("answer").asText()).isEqualTo("文件中沒有相關資訊");
        verify(embeddings, never()).ofQuestion(anyString());
    }

    @ParameterizedTest
    @CsvSource({"a.pdf, x, INVALID_FILE_TYPE", "a.md.exe, x, INVALID_FILE_TYPE", "a.md, ' ', EMPTY_FILE", "'', x, INVALID_FILE_TYPE"})
    void unusableFiles(String name, String content, String code) throws Exception {
        MockHttpServletResponse response = upload("admin", name, text(content));
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(body(response).get("error").asText()).isIn(code, "MISSING_FILE");
    }

    @Test
    void refusedImportsAreAuditedAndCostNothing() throws Exception {
        assertError(upload("admin", "a.TXT", new byte[] {(byte) 0xff}), 400, "INVALID_ENCODING");
        assertThat(lastAudit()).startsWith("admin RAG_IMPORT FAILED").contains("INVALID_ENCODING");
        assertError(upload("admin", "a.txt", text("word ".repeat(40_000))), 400, "DOCUMENT_TOO_LONG");
        verify(embeddings, never()).ofDocument(anyString(), anyList());
    }

    @Test
    void nothingIsStoredIfTheAiFails() throws Exception {
        when(embeddings.ofDocument(anyString(), anyList())).thenThrow(new AiUnavailableException("AI_BUSY", "busy"));
        long before = jdbc.sql("SELECT count(*) FROM documents").query(Long.class).single();
        assertError(upload("admin", "a.md", text("Oil")), 503, "AI_BUSY");
        assertThat(jdbc.sql("SELECT count(*) FROM documents").query(Long.class).single()).isEqualTo(before);
        assertThat(lastAudit()).startsWith("admin RAG_IMPORT FAILED").contains("AI_BUSY");
    }

    @Test
    void badQuestionsAndLimits() throws Exception {
        assertError(ask("viewer", null), 400, "INVALID_QUESTION");
        assertError(ask("viewer", "two\nlines"), 400, "INVALID_QUESTION");
        assertError(ask("viewer", "x".repeat(301)), 400, "INVALID_QUESTION");
        assertThat(lastAudit()).startsWith("viewer RAG_ASK DENIED").contains("INVALID_QUESTION");
        ask("viewer", "4");
        ask("viewer", "5");
        assertError(ask("viewer", "6"), 429, "TOO_MANY_REQUESTS");
        assertThat(lastAudit()).startsWith("viewer RAG_ASK DENIED").contains("RATE_LIMITED");
    }

    @Test
    void dailyLimits() throws Exception {
        fillAudit("engineer", RagService.PER_DAY, "SUCCESS");
        assertError(ask("engineer", "q"), 429, "AI_DAILY_LIMIT");
        fillAudit("viewer", RagService.PER_DAY, "DENIED");
        assertThat(ask("viewer", "refused questions do not count").getStatus()).isEqualTo(200);
        fillAudit("admin", RagService.PER_DAY_IN_TOTAL - RagService.PER_DAY, "FAILED");
        assertError(ask("viewer", "q"), 429, "AI_DAILY_LIMIT");
    }

    private void fillAudit(String user, int entries, String outcome) {
        jdbc.sql("INSERT INTO audit_logs (user_id, action, outcome) SELECT :u, 'RAG_ASK', :o FROM generate_series(1, :n)")
                .param("u", id(user)).param("o", outcome).param("n", entries).update();
    }

    @Test
    void withoutAKeyBothAreSwitchedOff() throws Exception {
        when(provider.isConfigured()).thenReturn(false);
        assertError(ask("viewer", "q"), 503, "AI_NOT_CONFIGURED");
        assertError(upload("admin", "a.md", text("Oil")), 503, "AI_NOT_CONFIGURED");
        verify(model, never()).answer(any(), any());
    }
}
