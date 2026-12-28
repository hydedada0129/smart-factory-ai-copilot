/*
 * Responsibility: the import endpoints: upload checks, ownership, failures, and the same file uploaded twice
 * at the same moment. The data-service is replaced; scripts/smoke_import.py covers the real one.
 * Transactions commit here, so every import below ends without storing factory data.
 */
package com.smartfactory.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.auth.SessionTokens;
import com.smartfactory.auth.UserRepository;
import com.smartfactory.common.RateLimiter;
import com.smartfactory.common.error.ApiException;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = "smartfactory.demo.enabled=true")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class ImportApiTest {

    /** Refused by the rules (unknown machine), so nothing is stored. */
    private static final CleanedFile ALL_REFUSED =
            CsvRows.file(CsvRows.MEASUREMENTS, "NOPE-1,2020-01-05T00:00:00Z,1,1");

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
    @MockitoBean
    private DataServiceClient dataService;
    @MockitoBean
    private ImportRecorder recorder;

    @BeforeEach
    void reset() {
        for (String user : new String[] {"engineer", "engineer2", "admin"}) {
            limiter.forget("import:" + users.findByUsername(user).orElseThrow().user().id());
        }
        when(dataService.clean(any(), anyString())).thenReturn(ALL_REFUSED);
    }

    private Cookie session(String user) {
        var account = users.findByUsername(user).orElseThrow();
        return new Cookie("__Host-session", tokens.start(account.user().id(), account.tokenVersion()).value());
    }

    private MockHttpServletResponse upload(String user, String name, byte[] content) throws Exception {
        return mvc.perform(multipart("/api/imports").file(new MockMultipartFile("file", name, "text/csv", content))
                .param("type", "MEASUREMENTS").secure(true)
                .cookie(session(user), new Cookie("__Host-XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t"))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse call(String user, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.secure(true).cookie(session(user))).andReturn().getResponse();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString());
    }

    private static byte[] newFile() {
        return ("file " + UUID.randomUUID()).getBytes();
    }

    private void assertError(MockHttpServletResponse response, int status, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(body(response).get("error").asText()).isEqualTo(code);
    }

    @Test
    void viewersCannotImportOrSeeImports() throws Exception {
        assertThat(upload("viewer", "a.csv", newFile()).getStatus()).isEqualTo(403);
        assertThat(call("viewer", get("/api/imports")).getStatus()).isEqualTo(403);
        assertThat(call("viewer", get("/api/imports/1")).getStatus()).isEqualTo(403);
        assertThat(mvc.perform(get("/api/imports")).andReturn().getResponse().getStatus()).isEqualTo(401);
        verify(dataService, never()).clean(any(), anyString());
    }

    @Test
    void engineersSeeOnlyTheirOwnImportsAndAdminsSeeAll() throws Exception {
        MockHttpServletResponse response = upload("engineer", "mine.csv", newFile());
        assertError(response, 400, "NO_VALID_ROWS");
        String id = body(response).get("importId").asText();

        JsonNode mine = body(call("engineer", get("/api/imports/" + id)));
        assertThat(mine.at("/batch/status").asText()).isEqualTo("FAILED");
        assertThat(mine.at("/batch/rejectedRows").asInt()).isEqualTo(1);
        assertThat(mine.at("/rejections/0/reason").asText()).isEqualTo("UNKNOWN_EQUIPMENT");
        assertThat(mine.at("/rejections/0/raw/equipment_code").asText()).isEqualTo("NOPE-1");

        assertThat(call("engineer2", get("/api/imports/" + id)).getStatus()).as("hidden, not forbidden").isEqualTo(404);
        assertThat(body(call("engineer2", get("/api/imports?size=200"))).get("items").findValuesAsText("id"))
                .doesNotContain(id);
        assertThat(call("admin", get("/api/imports/" + id)).getStatus()).isEqualTo(200);
        assertThat(body(call("admin", get("/api/imports?size=5"))).get("items").findValuesAsText("id")).contains(id);
    }

    @ParameterizedTest
    @CsvSource({"a.exe, INVALID_FILE_TYPE", "a.csv.html, INVALID_FILE_TYPE", "'', MISSING_FILE"})
    void refusesOtherFileTypes(String name, String code) throws Exception {
        MockHttpServletResponse response = upload("engineer", name, newFile());
        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(body(response).get("error").asText()).isIn(code, "INVALID_FILE_TYPE");
    }

    @Test
    void refusesEmptyFilesAndMissingFields() throws Exception {
        assertError(upload("engineer", "a.csv", new byte[0]), 400, "EMPTY_FILE");
        assertThat(mvc.perform(multipart("/api/imports").param("type", "MEASUREMENTS").secure(true)
                .cookie(session("engineer"), new Cookie("__Host-XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t"))
                .andReturn().getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void refusesTextThatIsNotUtf8() throws Exception {
        byte[] content = Arrays.copyOf(newFile(), 60);
        content[50] = (byte) 0xff;
        assertError(upload("engineer", "a.csv", content), 400, "INVALID_ENCODING");
    }

    @Test
    void fileNamesCannotContainAPath() {
        assertThat(ImportController.displayName("../../etc/x.csv")).isEqualTo("x.csv");
        assertThat(ImportController.displayName("C:\\temp\\x.csv")).isEqualTo("x.csv");
        assertThat(ImportController.displayName("a\0b\n.csv")).isEqualTo("a_b_.csv");
        assertThat(ImportController.displayName("x".repeat(400) + ".csv")).hasSize(255).endsWith(".csv");
    }

    /** The second upload arrives while the first is still being checked. */
    @Test
    void theSameFileAtTheSameTimeIsProcessedOnce() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch goOn = new CountDownLatch(1);
        when(dataService.clean(any(), anyString())).thenAnswer(call -> {
            checking.countDown();
            assertThat(goOn.await(20, TimeUnit.SECONDS)).isTrue();
            return ALL_REFUSED;
        });
        byte[] content = newFile();
        CompletableFuture<MockHttpServletResponse> first = CompletableFuture.supplyAsync(() -> {
            try {
                return upload("engineer", "a.csv", content);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            assertThat(checking.await(20, TimeUnit.SECONDS)).isTrue();
            MockHttpServletResponse second = upload("engineer2", "b.csv", content);
            assertError(second, 409, "IMPORT_IN_PROGRESS");
            assertThat(second.getContentAsString()).doesNotContain("engineer", "importId");
            assertError(upload("engineer", "c.csv", newFile()), 409, "ANOTHER_IMPORT_RUNNING");
        } finally {
            goOn.countDown();
        }
        assertError(first.get(20, TimeUnit.SECONDS), 400, "NO_VALID_ROWS");
        verify(dataService).clean(any(), anyString());
    }

    @Test
    void anUnavailableDataServiceFailsTheImportAndAllowsARetry() throws Exception {
        byte[] content = newFile();
        when(dataService.clean(any(), anyString())).thenThrow(
                new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLEANING_UNAVAILABLE", "later"));
        assertError(upload("engineer", "a.csv", content), 503, "CLEANING_UNAVAILABLE");
        assertError(upload("engineer", "a.csv", content), 503, "CLEANING_UNAVAILABLE");
    }

    @Test
    void withoutTheOriginalFileNothingIsImported() throws Exception {
        doThrow(new IllegalStateException("mongo://secret-host is down")).when(recorder)
                .saveFile(anyLong(), anyString(), anyString(), any());
        MockHttpServletResponse response = upload("engineer", "a.csv", newFile());
        assertError(response, 500, "IMPORT_ERROR");
        assertThat(response.getContentAsString()).doesNotContain("secret-host");
        verify(dataService, never()).clean(any(), anyString());
    }

    /** The backend stalled for over 5 minutes and someone else's upload has replaced this import. */
    @Test
    void anImportThatWasReplacedStoresNothing() throws Exception {
        String at = "2020-02-02T00:00:00Z";
        when(dataService.clean(any(), anyString())).thenAnswer(call -> {
            jdbc.sql("""
                    UPDATE import_batches SET status = 'FAILED', finished_at = now(), error_code = 'ABANDONED'
                    WHERE status = 'PROCESSING' AND submitted_by = (SELECT id FROM users WHERE username = 'engineer')
                    """).update();
            return CsvRows.file(CsvRows.MEASUREMENTS, "ETCH-01," + at + ",66,1");
        });
        MockHttpServletResponse response = upload("engineer", "a.csv", newFile());

        assertError(response, 500, "IMPORT_ERROR");
        assertThat(jdbc.sql("SELECT count(*) FROM measurements WHERE recorded_at = '" + at + "'")
                .query(Long.class).single()).as("rolled back").isZero();
        assertThat(jdbc.sql("SELECT error_code FROM import_batches WHERE id = :id")
                .param("id", body(response).get("importId").asLong()).query(String.class).single())
                .isEqualTo("ABANDONED");
    }

    @Test
    void anAbandonedImportIsTakenOver() throws Exception {
        byte[] content = newFile();
        String id = body(upload("engineer", "a.csv", content)).get("importId").asText();
        jdbc.sql("""
                UPDATE import_batches SET status = 'PROCESSING', finished_at = NULL,
                       created_at = now() - INTERVAL '4 minutes' WHERE id = :id
                """).param("id", Long.parseLong(id)).update();
        assertError(upload("engineer2", "a.csv", content), 409, "IMPORT_IN_PROGRESS");

        jdbc.sql("UPDATE import_batches SET created_at = now() - INTERVAL '6 minutes' WHERE id = :id")
                .param("id", Long.parseLong(id)).update();
        assertError(upload("engineer2", "a.csv", content), 400, "NO_VALID_ROWS");
        assertThat(body(call("engineer", get("/api/imports/" + id))).at("/batch/errorCode").asText())
                .isEqualTo("ABANDONED");
    }

    @Test
    void uploadsAreRateLimited() throws Exception {
        for (int i = 0; i < ImportService.UPLOADS_PER_WINDOW; i++) {
            assertThat(upload("admin", "a.csv", newFile()).getStatus()).isEqualTo(400);
        }
        MockHttpServletResponse blocked = upload("admin", "a.csv", newFile());
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotNull();
    }
}
