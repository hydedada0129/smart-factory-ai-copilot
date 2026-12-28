/*
 * Responsibility: the alarm Pareto against separately written SQL, and the "most alarms yesterday" answer
 * the demo data is built around. Needs a seeded database.
 */
package com.smartfactory.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
class AlarmParetoApiTest {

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

    private MockHttpServletResponse call(String query) throws Exception {
        var viewer = users.findByUsername("viewer").orElseThrow();
        String token = tokens.start(viewer.user().id(), viewer.tokenVersion()).value();
        return mvc.perform(get("/api/dashboard/alarm-pareto?" + query).secure(true)
                .cookie(new Cookie("__Host-session", token))).andReturn().getResponse();
    }

    private LocalDate lastDay() {
        return jdbc.sql("SELECT (max(recorded_at) AT TIME ZONE 'Asia/Taipei')::date FROM measurements")
                .query(LocalDate.class).single();
    }

    @ParameterizedTest
    @CsvSource({"CODE, c.code", "EQUIPMENT, e.equipment_code"})
    void ranksLikeSeparatelyWrittenSql(String group, String column) throws Exception {
        LocalDate to = lastDay();
        LocalDate from = to.minusDays(29);
        JsonNode pareto = json.readTree(call("groupBy=" + group + "&from=" + from + "&to=" + to).getContentAsString());

        var expected = jdbc.sql("""
                SELECT %1$s FROM alarms a JOIN alarm_codes c ON c.id = a.alarm_code_id JOIN equipment e ON e.id = a.equipment_id
                WHERE (a.raised_at AT TIME ZONE 'Asia/Taipei')::date BETWEEN :from AND :to
                GROUP BY 1 ORDER BY count(*) DESC, 1
                """.formatted(column)).param("from", from).param("to", to).query(String.class).list();
        JsonNode items = pareto.get("items");
        assertThat(items.findValuesAsText("key")).isEqualTo(expected);
        long sum = 0;
        for (JsonNode item : items) {
            sum += item.get("count").asLong();
        }
        assertThat(sum).isEqualTo(pareto.get("total").asLong()).isPositive();
        assertThat(items.get(items.size() - 1).get("cumulativePercent").decimalValue()).isEqualByComparingTo("100");
    }

    @Test
    void namesTheMachineWithMostAlarmsYesterday() throws Exception {
        LocalDate day = lastDay();
        JsonNode items = json.readTree(call("groupBy=EQUIPMENT&from=" + day + "&to=" + day).getContentAsString())
                .get("items");
        assertThat(items.get(0).get("key").asText()).isEqualTo("CVD-02");
        assertThat(items.get(0).get("count").asInt()).isGreaterThan(items.get(1).get("count").asInt());
    }

    @Test
    void aPeriodWithoutAlarmsIsEmpty() throws Exception {
        MockHttpServletResponse response = call("from=2001-01-01&to=2001-01-02");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(json.readTree(response.getContentAsString()).get("items")).isEmpty();
    }

    @Test
    void badParametersAre400AndNoLoginIs401() throws Exception {
        assertThat(call("groupBy=password").getStatus()).isEqualTo(400);
        assertThat(call("from=2025-01-01&to=2025-12-31").getStatus()).isEqualTo(400);
        assertThat(mvc.perform(get("/api/dashboard/alarm-pareto")).andReturn().getResponse().getStatus()).isEqualTo(401);
    }
}
