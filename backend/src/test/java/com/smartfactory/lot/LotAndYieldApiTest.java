/*
 * Responsibility: lot search, one lot traced from start to end, and the daily yield. Uses its own lots in
 * 2020, before the demo data, and rolls them back. Needs a seeded database.
 */
package com.smartfactory.lot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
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
class LotAndYieldApiTest {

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

    private MockHttpServletResponse call(String url, Object... parts) throws Exception {
        var viewer = users.findByUsername("viewer").orElseThrow();
        String token = tokens.start(viewer.user().id(), viewer.tokenVersion()).value();
        return mvc.perform(get(url, parts).secure(true).cookie(new Cookie("__Host-session", token)))
                .andReturn().getResponse();
    }

    private JsonNode ok(String url, Object... parts) throws Exception {
        MockHttpServletResponse response = call(url, parts);
        assertThat(response.getStatus()).as(url).isEqualTo(200);
        return json.readTree(response.getContentAsString());
    }

    private void lot(String code) {
        jdbc.sql("INSERT INTO production_lots (lot_code, product_id, quantity) VALUES (:code, 1, 500)")
                .param("code", code).update();
    }

    private void run(String lot, int step, String machine, String from, String to, int total, int passed) {
        jdbc.sql("""
                INSERT INTO lot_equipment_runs (lot_id, step_no, equipment_id, started_at, ended_at, units_total, units_passed)
                SELECT l.id, :step, e.id, CAST(:from AS timestamptz), CAST(:to AS timestamptz), :total, :passed
                FROM production_lots l, equipment e WHERE l.lot_code = :lot AND e.equipment_code = :machine
                """)
                .param("lot", lot).param("step", step).param("machine", machine).param("from", from).param("to", to)
                .param("total", total).param("passed", passed).update();
    }

    private void alarm(String machine, String code, String from, String to) {
        long event = jdbc.sql("""
                INSERT INTO equipment_events (equipment_id, event_id, event_type, payload_hash, occurred_at)
                SELECT id, :id, 'ALARM_RAISED', repeat('0', 64), CAST(:from AS timestamptz) FROM equipment
                WHERE equipment_code = :machine RETURNING id
                """).param("id", "T-" + UUID.randomUUID()).param("from", from).param("machine", machine)
                .query(Long.class).single();
        jdbc.sql("""
                INSERT INTO alarms (equipment_id, alarm_code_id, status, raised_event_id, raised_at, condition_ended_at)
                SELECT e.id, c.id, 'RAISED', :event, CAST(:from AS timestamptz), CAST(:to AS timestamptz)
                FROM equipment e, alarm_codes c WHERE e.equipment_code = :machine AND c.code = :code
                """).param("event", event).param("from", from).param("to", to).param("machine", machine)
                .param("code", code).update();
    }

    @Test
    void tracesALotFromStartToEndWithTheAlarmsOfEachRun() throws Exception {
        lot("T.LOT_1");
        run("T.LOT_1", 2, "CVD-01", "2020-03-01T04:00:00Z", "2020-03-01T06:00:00Z", 480, 360);
        run("T.LOT_1", 1, "ETCH-01", "2020-03-01T01:00:00Z", "2020-03-01T03:00:00Z", 500, 480);
        alarm("CVD-01", "TEMP_HIGH", "2020-03-01T03:30:00Z", "2020-03-01T04:30:00Z");       // already active at the start
        alarm("CVD-01", "VIB_HIGH", "2020-03-01T05:00:00Z", "2020-03-01T05:10:00Z");        // inside
        alarm("CVD-01", "DOOR_OPEN", "2020-03-01T03:00:00Z", "2020-03-01T04:00:00Z");       // ended as the run began
        alarm("CVD-01", "LOAD_JAM", "2020-03-01T06:00:00Z", "2020-03-01T07:00:00Z");        // raised as the run ended
        alarm("ETCH-02", "TEMP_HIGH", "2020-03-01T01:30:00Z", "2020-03-01T02:00:00Z");      // another machine

        JsonNode trace = ok("/api/lots/T.LOT_1/trace");

        assertThat(trace.at("/lot/yieldPercent").decimalValue()).isEqualByComparingTo("85.71");   // 840 of 980
        assertThat(trace.at("/lot/startedAt").asText()).isEqualTo("2020-03-01T01:00:00Z");
        assertThat(trace.at("/lot/endedAt").asText()).isEqualTo("2020-03-01T06:00:00Z");
        JsonNode runs = trace.get("runs");
        assertThat(runs.findValuesAsText("equipmentCode")).containsExactly("ETCH-01", "CVD-01");
        assertThat(runs.get(0).get("alarms")).isEmpty();
        assertThat(runs.get(1).get("alarms").findValuesAsText("code")).containsExactly("TEMP_HIGH", "VIB_HIGH");
        assertThat(runs.get(1).get("yieldPercent").decimalValue()).isEqualByComparingTo("75");
    }

    @Test
    void aSeededLotMatchesTheDatabase() throws Exception {
        String code = jdbc.sql("SELECT max(lot_code) FROM production_lots WHERE lot_code LIKE 'LOT-0%'")
                .query(String.class).single();
        JsonNode runs = ok("/api/lots/{code}/trace", code).get("runs");
        assertThat(runs.findValuesAsText("equipmentCode")).hasSize(5).isEqualTo(jdbc.sql("""
                SELECT e.equipment_code FROM lot_equipment_runs r JOIN equipment e ON e.id = r.equipment_id
                JOIN production_lots l ON l.id = r.lot_id WHERE l.lot_code = :code ORDER BY r.step_no
                """).param("code", code).query(String.class).list());
    }

    @Test
    void searchFindsPartsOfACodeAndTreatsUnderscoreLiterally() throws Exception {
        lot("T_X1");
        lot("TAX1");
        JsonNode found = ok("/api/lots?search=t_x");
        assertThat(found.get("total").asInt()).isEqualTo(1);
        assertThat(found.at("/items/0/code").asText()).isEqualTo("T_X1");
        assertThat(found.at("/items/0/runs").asInt()).isZero();
        assertThat(found.at("/items/0/yieldPercent").isNull()).as("no runs is not 0 %").isTrue();
        assertThat(ok("/api/lots?search=NOTHING").get("items")).isEmpty();
    }

    @Test
    void newestLotsComeFirst() throws Exception {
        assertThat(ok("/api/lots?size=200").get("items").findValuesAsText("id")).isEqualTo(jdbc.sql("""
                SELECT l.id FROM production_lots l LEFT JOIN lot_equipment_runs r ON r.lot_id = l.id
                GROUP BY l.id ORDER BY min(r.started_at) DESC NULLS LAST, l.id DESC
                """).query(String.class).list());
    }

    @Test
    void yieldIsWeightedByUnitsAndCountedOnTheTaipeiDayTheRunEnded() throws Exception {
        lot("T-Y");
        run("T-Y", 1, "ETCH-01", "2020-03-09T15:00:00Z", "2020-03-09T16:00:00Z", 900, 900);   // 10 March 00:00 in Taipei
        run("T-Y", 2, "ETCH-01", "2020-03-10T15:00:00Z", "2020-03-10T15:59:59Z", 100, 50);    // 10 March 23:59:59
        run("T-Y", 3, "ETCH-01", "2020-03-11T15:00:00Z", "2020-03-11T16:00:00Z", 10, 0);      // 12 March 00:00

        JsonNode trend = ok("/api/dashboard/yield-trend?from=2020-03-09&to=2020-03-12");

        JsonNode points = trend.get("points");
        assertThat(points.findValuesAsText("date")).containsExactly("2020-03-09", "2020-03-10", "2020-03-11", "2020-03-12");
        assertThat(points.get(0).get("yieldPercent").isNull()).isTrue();
        assertThat(points.get(1).get("yieldPercent").decimalValue()).as("950 of 1000, not the average of 100 and 50")
                .isEqualByComparingTo("95");
        assertThat(points.get(1).get("runs").asInt()).isEqualTo(2);
        assertThat(points.get(2).get("runs").asInt()).isZero();
        assertThat(points.get(3).get("yieldPercent").decimalValue()).isEqualByComparingTo("0");
        assertThat(trend.get("unitsTotal").asInt()).isEqualTo(1010);
        assertThat(trend.get("yieldPercent").decimalValue()).isEqualByComparingTo("94.06");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/lots?search=a%25b", "/api/lots?search=<script>", "/api/lots?size=201",
            "/api/dashboard/yield-trend?from=2020-01-02&to=2020-01-01"})
    void badRequestsAre400(String url) throws Exception {
        assertThat(call(url).getStatus()).isEqualTo(400);
    }

    @Test
    void oddTextIsRefusedCleanly() throws Exception {
        assertThat(call("/api/lots?search={s}", "a\0b").getStatus()).isEqualTo(400);
        assertThat(call("/api/lots/{code}/trace", "NO-SUCH-LOT").getStatus()).isEqualTo(404);
        assertThat(call("/api/lots/{code}/trace", "a'b").getStatus()).isEqualTo(404);
    }

    @Test
    void everythingNeedsALogin() throws Exception {
        for (String url : List.of("/api/lots", "/api/lots/LOT-0001/trace", "/api/dashboard/yield-trend")) {
            assertThat(mvc.perform(get(url)).andReturn().getResponse().getStatus()).as(url).isEqualTo(401);
        }
    }
}
