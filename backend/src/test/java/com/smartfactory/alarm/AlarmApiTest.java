/*
 * Responsibility: alarm search, the acknowledge and clear rules, who may use them, and their audit trail.
 * Every test is rolled back. Needs a seeded database.
 */
package com.smartfactory.alarm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.auth.SessionTokens;
import com.smartfactory.auth.UserRepository;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = "smartfactory.demo.enabled=true")
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class AlarmApiTest {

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

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String user) throws Exception {
        var account = users.findByUsername(user).orElseThrow();
        String token = tokens.start(account.user().id(), account.tokenVersion()).value();
        return mvc.perform(request.secure(true).cookie(new Cookie("__Host-session", token))).andReturn().getResponse();
    }

    private MockHttpServletResponse act(long id, String action, String user, String body) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/alarms/" + id + "/" + action)
                .cookie(new Cookie("__Host-XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t");
        return send(body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body), user);
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString());
    }

    private void assertConflict(MockHttpServletResponse response, String code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(body(response).get("error").asText()).isEqualTo(code);
    }

    /** SQL expressions for the times, e.g. {@code now()} or {@code NULL}. */
    private long newAlarm(String raisedAt, String endedAt) {
        long event = jdbc.sql("""
                INSERT INTO equipment_events (equipment_id, event_id, event_type, payload_hash, occurred_at)
                VALUES (1, :id, 'ALARM_RAISED', repeat('0', 64), %s) RETURNING id
                """.formatted(raisedAt)).param("id", "T-" + UUID.randomUUID()).query(Long.class).single();
        return jdbc.sql("""
                INSERT INTO alarms (equipment_id, alarm_code_id, status, raised_event_id, raised_at, condition_ended_at)
                VALUES (1, 1, 'RAISED', :event, %s, %s) RETURNING id
                """.formatted(raisedAt, endedAt)).param("event", event).query(Long.class).single();
    }

    private long endedAlarm() {
        return newAlarm("now() - INTERVAL '2 hours'", "now() - INTERVAL '1 hour'");
    }

    private long audited(String action, long id) {
        return jdbc.sql("SELECT count(*) FROM audit_logs WHERE action = :a AND target_type = 'ALARM' AND target_id = :id")
                .param("a", action).param("id", Long.toString(id)).query(Long.class).single();
    }

    @Test
    void fullLifecycleRecordsWhoDidWhat() throws Exception {
        long id = endedAlarm();

        JsonNode acknowledged = body(act(id, "acknowledge", "engineer", null));
        assertThat(acknowledged.get("status").asText()).isEqualTo("ACKNOWLEDGED");
        assertThat(acknowledged.get("acknowledgedBy").asText()).isNotBlank();
        assertThat(acknowledged.get("acknowledgedAt").isNull()).isFalse();

        JsonNode cleared = body(act(id, "clear", "admin", "{\"note\":\"  Replaced heater  \"}"));
        assertThat(cleared.get("status").asText()).isEqualTo("CLEARED");
        assertThat(cleared.get("note").asText()).isEqualTo("Replaced heater");
        assertThat(cleared.get("clearedBy")).isNotEqualTo(cleared.get("acknowledgedBy"));
        assertThat(audited("ALARM_ACKNOWLEDGED", id)).isEqualTo(1);
        assertThat(audited("ALARM_CLEARED", id)).isEqualTo(1);
    }

    @Test
    void stepsCannotBeSkippedOrRepeated() throws Exception {
        long id = endedAlarm();
        assertConflict(act(id, "clear", "engineer", null), "ALARM_NOT_ACKNOWLEDGED");

        assertThat(act(id, "acknowledge", "engineer", null).getStatus()).isEqualTo(200);
        assertConflict(act(id, "acknowledge", "engineer2", null), "ALARM_NOT_RAISED");

        assertThat(act(id, "clear", "engineer", null).getStatus()).as("the note is optional").isEqualTo(200);
        assertConflict(act(id, "clear", "engineer", null), "ALARM_NOT_ACKNOWLEDGED");
        assertConflict(act(id, "acknowledge", "engineer", null), "ALARM_NOT_RAISED");
        assertThat(audited("ALARM_ACKNOWLEDGED", id) + audited("ALARM_CLEARED", id)).isEqualTo(2);
    }

    @Test
    void cannotBeClearedWhileTheMachineStillReportsIt() throws Exception {
        long id = newAlarm("now() - INTERVAL '2 hours'", "NULL");
        assertThat(act(id, "acknowledge", "engineer", null).getStatus()).isEqualTo(200);

        assertConflict(act(id, "clear", "engineer", null), "ALARM_CONDITION_ACTIVE");
        assertThat(audited("ALARM_CLEARED", id)).isZero();
    }

    /** Machine clocks may run up to 5 minutes ahead; that must not end in a database error. */
    @Test
    void worksWhenTheMachinesClockIsAhead() throws Exception {
        long id = newAlarm("now() + INTERVAL '2 minutes'", "now() + INTERVAL '3 minutes'");
        assertThat(act(id, "acknowledge", "engineer", null).getStatus()).isEqualTo(200);
        assertThat(act(id, "clear", "engineer", null).getStatus()).isEqualTo(200);
    }

    @Test
    void viewersMayLookButNotAct() throws Exception {
        long id = endedAlarm();
        assertThat(send(get("/api/alarms"), "viewer").getStatus()).isEqualTo(200);
        assertThat(act(id, "acknowledge", "viewer", null).getStatus()).isEqualTo(403);
        assertThat(act(id, "clear", "viewer", null).getStatus()).isEqualTo(403);
        assertThat(jdbc.sql("SELECT status FROM alarms WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo("RAISED");
    }

    @Test
    void actingNeedsACsrfToken() throws Exception {
        long id = endedAlarm();
        assertThat(send(post("/api/alarms/" + id + "/acknowledge"), "engineer").getStatus()).isEqualTo(403);
    }

    @Test
    void nobodyGetsInWithoutALogin() throws Exception {
        assertThat(mvc.perform(get("/api/alarms")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void unknownAlarmsAre404() throws Exception {
        assertThat(act(999_999, "acknowledge", "engineer", null).getStatus()).isEqualTo(404);
        assertThat(act(999_999, "clear", "engineer", null).getStatus()).isEqualTo(404);
    }

    @Test
    void unusableNotesAre400AndChangeNothing() throws Exception {
        long id = endedAlarm();
        act(id, "acknowledge", "engineer", null);
        for (String note : new String[] {"x".repeat(501), "a\0b"}) {
            MockHttpServletResponse response = act(id, "clear", "engineer", json.writeValueAsString(Map.of("note", note)));
            assertThat(response.getStatus()).isEqualTo(400);
            assertThat(body(response).get("error").asText()).isEqualTo("INVALID_NOTE");
        }
        assertThat(act(id, "clear", "engineer", "{\"note\":\"" + "x".repeat(500) + "\"}").getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({
            "status=RAISED, a.status = 'RAISED'",
            "severity=CRITICAL, c.severity = 'CRITICAL'",
            "equipmentId=9, a.equipment_id = 9",
            "status=CLEARED&severity=WARNING, a.status = 'CLEARED' AND c.severity = 'WARNING'",
            "'', TRUE"})
    void filtersMatchSeparatelyWrittenSql(String query, String condition) throws Exception {
        JsonNode page = body(send(get("/api/alarms?size=200&" + query), "viewer"));
        var expected = jdbc.sql("SELECT a.id FROM alarms a JOIN alarm_codes c ON c.id = a.alarm_code_id WHERE "
                + condition + " ORDER BY a.raised_at DESC, a.id DESC").query(String.class).list();
        assertThat(expected).isNotEmpty();
        assertThat(page.get("total").asInt()).isEqualTo(expected.size());
        assertThat(page.get("items").findValuesAsText("id")).isEqualTo(expected);
    }

    @Test
    void datesAreTaipeiDaysAndNoDatesMeansAllTime() throws Exception {
        long lastMinute = newAlarm("'2020-03-10T15:59:59Z'", "'2020-03-10T17:00:00Z'");
        newAlarm("'2020-03-10T17:30:00Z'", "'2020-03-10T18:00:00Z'");

        JsonNode day = body(send(get("/api/alarms?from=2020-03-10&to=2020-03-10"), "viewer"));
        assertThat(day.get("items").findValuesAsText("id")).containsExactly(Long.toString(lastMinute));

        long all = jdbc.sql("SELECT count(*) FROM alarms").query(Long.class).single();
        assertThat(body(send(get("/api/alarms?size=1"), "viewer")).get("total").asLong()).isEqualTo(all);
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=OPEN", "severity=x", "equipmentId=abc", "size=0", "size=201", "page=-1",
            "from=2026-01-02&to=2026-01-01"})
    void badFiltersAre400(String query) throws Exception {
        assertThat(send(get("/api/alarms?" + query), "viewer").getStatus()).isEqualTo(400);
    }
}
