/*
 * Responsibility: equipment, status history and measurement endpoints against the seeded database,
 * compared with separately written SQL.
 */
package com.smartfactory.equipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.auth.SessionTokens;
import com.smartfactory.auth.UserRepository;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = "smartfactory.demo.enabled=true")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class EquipmentApiTest {

    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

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

    private MockHttpServletResponse call(String user, String url) throws Exception {
        var account = users.findByUsername(user).orElseThrow();
        Cookie session = new Cookie("__Host-session",
                tokens.start(account.user().id(), account.tokenVersion()).value());
        return mvc.perform(get(url).secure(true).cookie(session)).andReturn().getResponse();
    }

    private JsonNode ok(String url) throws Exception {
        MockHttpServletResponse response = call("viewer", url);
        assertThat(response.getStatus()).as(url).isEqualTo(200);
        return json.readTree(response.getContentAsString());
    }

    private long machine() {
        return jdbc.sql("SELECT id FROM equipment WHERE equipment_code = 'CVD-02'").query(Long.class).single();
    }

    /** The last day the seed covers completely. */
    private LocalDate lastDay() {
        return jdbc.sql("SELECT (max(recorded_at) AT TIME ZONE 'Asia/Taipei')::date FROM measurements")
                .query(LocalDate.class).single();
    }

    @Test
    void listsEveryMachineWithItsLatestStatus() throws Exception {
        JsonNode list = ok("/api/equipment");

        assertThat(list).hasSize(20);
        assertThat(list.findValuesAsText("code")).isSorted();
        List<String> expected = jdbc.sql("""
                SELECT DISTINCT ON (e.equipment_code) h.status FROM equipment e
                JOIN equipment_status_history h ON h.equipment_id = e.id
                ORDER BY e.equipment_code, h.started_at DESC, h.id DESC
                """).query(String.class).list();
        assertThat(list.findValuesAsText("status")).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"viewer", "engineer", "admin"})
    void everyRoleMayRead(String user) throws Exception {
        for (String url : List.of("/api/equipment", "/api/equipment/1/status-history", "/api/equipment/1/measurements")) {
            assertThat(call(user, url).getStatus()).as(url).isEqualTo(200);
        }
    }

    @Test
    void nobodyReadsWithoutALogin() throws Exception {
        for (String url : List.of("/api/equipment", "/api/equipment/1/status-history", "/api/equipment/1/measurements")) {
            assertThat(mvc.perform(get(url)).andReturn().getResponse().getStatus()).as(url).isEqualTo(401);
        }
    }

    @Test
    void oneDayOfMeasurementsIsATaipeiDay() throws Exception {
        LocalDate day = lastDay();
        JsonNode trend = ok("/api/equipment/" + machine() + "/measurements?from=" + day + "&to=" + day);

        assertThat(trend.get("timeZone").asText()).isEqualTo("Asia/Taipei");
        assertThat(trend.get("points")).hasSize(24);
        assertThat(Instant.parse(trend.get("points").get(0).get("at").asText()))
                .isEqualTo(day.atStartOfDay(TAIPEI).toInstant());
        assertThat(trend.get("temperatureMax").isNumber()).isTrue();
        assertThat(trend.get("points").get(0).get("vibrationMmS").isNumber()).isTrue();
    }

    @Test
    void statusPeriodsAreContiguousAndCoverTheDay() throws Exception {
        LocalDate day = lastDay();
        JsonNode periods = ok("/api/equipment/" + machine() + "/status-history?from=" + day.minusDays(6) + "&to=" + day)
                .get("periods");

        assertThat(periods).isNotEmpty();
        assertThat(Instant.parse(periods.get(0).get("startedAt").asText()))
                .as("the status already running when the range begins is included")
                .isBeforeOrEqualTo(day.minusDays(6).atStartOfDay(TAIPEI).toInstant());
        for (int i = 1; i < periods.size(); i++) {
            assertThat(periods.get(i).get("startedAt")).isEqualTo(periods.get(i - 1).get("endedAt"));
        }
    }

    @Test
    void aRangeWithoutDataIsEmptyNotAnError() throws Exception {
        assertThat(ok("/api/equipment/1/measurements?from=2001-01-01&to=2001-01-02").get("points")).isEmpty();
        assertThat(ok("/api/equipment/1/status-history?from=2001-01-01&to=2001-01-02").get("periods")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "999999, '', 404",
            "abc, '', 400",
            "1, ?from=2026-01-02&to=2026-01-01, 400",
            "1, ?from=2025-01-01&to=2025-12-31, 400",
            "1, ?from=not-a-date, 400",
            "1, ?from=+999999999-12-31, 400",
            "1, ?to=-999999999-01-01, 400"})
    void badRequestsAreRefusedCleanly(String id, String query, int expected) throws Exception {
        for (String resource : List.of("status-history", "measurements")) {
            MockHttpServletResponse response = call("viewer", "/api/equipment/" + id + "/" + resource + query);
            assertThat(response.getStatus()).as(resource).isEqualTo(expected);
            assertThat(response.getContentAsString()).doesNotContain("Exception", "java.", "SELECT");
        }
    }
}
