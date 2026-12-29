/*
 * Responsibility: login, roles, CSRF, rate limits and auditing through the real filter chain and database.
 * Needs a seeded database and the DEMO_* passwords from .env.
 */
package com.smartfactory.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = "smartfactory.demo.enabled=true")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "SMARTFACTORY_DB_TESTS", matches = "true")
class AuthApiTest {

    /**
     * Each login helper call uses its own address, so tests do not use up each other's rate limit. The random
     * start keeps runs apart too: audit rows from an earlier run cannot be deleted.
     */
    private static final AtomicInteger NEXT_IP = new AtomicInteger(ThreadLocalRandom.current().nextInt(1 << 23));

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private DemoProperties demo;
    @Value("${smartfactory.demo.passwords.viewer}")
    private String viewerPassword;

    private static String newIp() {
        int n = NEXT_IP.getAndIncrement();
        return "10." + (n >> 16 & 255) + "." + (n >> 8 & 255) + "." + (n & 255);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.secure(true)).andReturn().getResponse();
    }

    private Cookie csrf() throws Exception {
        return send(get("/api/auth/csrf")).getCookie(SecurityConfig.CSRF_COOKIE);
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) throws Exception {
        Cookie csrf = csrf();
        return request.cookie(csrf).header(SecurityConfig.CSRF_HEADER, csrf.getValue());
    }

    private MockHttpServletRequestBuilder loginBody(MockHttpServletRequestBuilder request, String user, String password,
                                                    String ip) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(new AuthController.LoginRequest(user, password)))
                .with(r -> {
                    r.setRemoteAddr(ip);
                    return r;
                });
    }

    private MockHttpServletResponse login(String user, String password, String ip) throws Exception {
        return send(loginBody(withCsrf(post("/api/auth/login")), user, password, ip));
    }

    private Cookie sessionOf(String user) throws Exception {
        MockHttpServletResponse response = login(user, demo.passwords().get(user), newIp());
        assertThat(response.getStatus()).as("login as " + user).isEqualTo(200);
        return response.getCookie(SessionCookie.NAME);
    }

    private long audited(String action, String outcome, String ip) {
        return jdbc.sql("SELECT count(*) FROM audit_logs WHERE action = :a AND outcome = :o AND host(source_ip) = :ip"
                        + " AND occurred_at > now() - INTERVAL '1 minute'")
                .param("a", action).param("o", outcome).param("ip", ip).query(Long.class).single();
    }

    @ParameterizedTest
    @CsvSource({"/api/auth/me", "/api/audit-logs", "/api/equipment", "/api/not-an-endpoint", "/"})
    void withoutASessionEverythingIs401(String path) throws Exception {
        MockHttpServletResponse response = send(get(path));
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(json.readTree(response.getContentAsString()).get("error").asText()).isEqualTo("NOT_LOGGED_IN");
    }

    @Test
    void healthIsPublic() throws Exception {
        assertThat(send(get("/api/health")).getStatus()).isEqualTo(200);
    }

    @Test
    void loginSetsAProtectedCookieAndNeverReturnsTheToken() throws Exception {
        String ip = newIp();
        MockHttpServletResponse response = login("viewer", viewerPassword, ip);

        String cookie = response.getHeaders("Set-Cookie").stream()
                .filter(c -> c.startsWith(SessionCookie.NAME)).findFirst().orElseThrow();
        assertThat(cookie).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/", "Max-Age=900")
                .doesNotContain("Domain");
        assertThat(response.getContentAsString()).contains("\"role\":\"VIEWER\"")
                .doesNotContain(response.getCookie(SessionCookie.NAME).getValue(), "password", "token");
        assertThat(audited("LOGIN", "SUCCESS", ip)).isEqualTo(1);
    }

    @Test
    void theSessionCookieIdentifiesTheUser() throws Exception {
        MockHttpServletResponse me = send(get("/api/auth/me").cookie(sessionOf("engineer")));
        assertThat(me.getStatus()).isEqualTo(200);
        assertThat(me.getContentAsString()).contains("\"username\":\"engineer\"", "\"role\":\"ENGINEER\"",
                "\"timeZone\":\"Asia/Taipei\"");
    }

    @Test
    void everyLoginFailureLooksTheSame() throws Exception {
        String ip = newIp();
        MockHttpServletResponse wrongPassword = login("viewer", "wrong-password", ip);
        MockHttpServletResponse unknownUser = login("nobody", "wrong-password", ip);
        MockHttpServletResponse tooLong = login("viewer", "x".repeat(500), ip);

        assertThat(List.of(wrongPassword.getStatus(), unknownUser.getStatus(), tooLong.getStatus())).containsOnly(401);
        assertThat(unknownUser.getContentAsString()).isEqualTo(wrongPassword.getContentAsString());
        assertThat(tooLong.getContentAsString()).isEqualTo(wrongPassword.getContentAsString());
        assertThat(audited("LOGIN", "FAILED", ip)).isEqualTo(3);
    }

    @Test
    void loginNeedsACsrfToken() throws Exception {
        MockHttpServletResponse missing = send(loginBody(post("/api/auth/login"), "viewer", viewerPassword, newIp()));
        MockHttpServletResponse wrong = send(loginBody(post("/api/auth/login"), "viewer", viewerPassword, newIp())
                .cookie(csrf()).header(SecurityConfig.CSRF_HEADER, "guess"));

        for (MockHttpServletResponse response : List.of(missing, wrong)) {
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getContentAsString()).contains("INVALID_CSRF_TOKEN");
            assertThat(response.getCookie(SessionCookie.NAME)).isNull();
        }
    }

    /** The case Spring's resource-server module would let through. */
    @Test
    void aValidSessionDoesNotReplaceTheCsrfToken() throws Exception {
        Cookie session = sessionOf("viewer");

        assertThat(send(post("/api/auth/logout").cookie(session)).getStatus()).isEqualTo(403);
        assertThat(send(get("/api/auth/me").cookie(session)).getStatus()).as("still logged in").isEqualTo(200);
    }

    @Test
    void logoutEndsEverySessionOfThatUser() throws Exception {
        Cookie laptop = sessionOf("engineer2");
        Cookie phone = sessionOf("engineer2");

        MockHttpServletResponse logout = send(withCsrf(post("/api/auth/logout")).cookie(laptop));

        assertThat(logout.getStatus()).isEqualTo(204);
        assertThat(logout.getCookie(SessionCookie.NAME).getMaxAge()).isZero();
        assertThat(send(get("/api/auth/me").cookie(laptop)).getStatus()).isEqualTo(401);
        assertThat(send(get("/api/auth/me").cookie(phone)).getStatus()).isEqualTo(401);
    }

    @ParameterizedTest
    @CsvSource({"viewer,403", "engineer,403", "admin,200"})
    void onlyAdminsReadTheAuditLog(String user, int expected) throws Exception {
        String ip = newIp();
        MockHttpServletResponse response = send(get("/api/audit-logs").cookie(sessionOf(user)).with(r -> {
            r.setRemoteAddr(ip);
            return r;
        }));
        assertThat(response.getStatus()).isEqualTo(expected);
        assertThat(audited("ACCESS_DENIED", "DENIED", ip)).isEqualTo(expected == 403 ? 1 : 0);
    }

    @Test
    void anEndpointNobodyDecidedOnIsClosedEvenForAdmins() throws Exception {
        assertThat(send(get("/api/not-an-endpoint").cookie(sessionOf("admin"))).getStatus()).isEqualTo(403);
    }

    @Test
    void auditLogPagingIsBounded() throws Exception {
        Cookie admin = sessionOf("admin");
        assertThat(json.readTree(send(get("/api/audit-logs?size=1").cookie(admin)).getContentAsString())
                .get("items")).hasSize(1);
        assertThat(send(get("/api/audit-logs?size=201").cookie(admin)).getStatus()).isEqualTo(400);
        assertThat(send(get("/api/audit-logs?page=-1").cookie(admin)).getStatus()).isEqualTo(400);
    }

    @Test
    void repeatedFailuresAreBlockedEvenWithTheRightPassword() throws Exception {
        String ip = newIp();
        for (int i = 0; i < AuthService.ATTEMPTS_PER_USER_AND_IP; i++) {
            assertThat(login("viewer", "wrong-password", ip).getStatus()).isEqualTo(401);
        }
        MockHttpServletResponse blocked = login("viewer", viewerPassword, ip);
        login("viewer", viewerPassword, ip);

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(Integer.parseInt(blocked.getHeader("Retry-After"))).isBetween(1, 300);
        assertThat(audited("LOGIN", "DENIED", ip)).as("audited once, not per attempt").isEqualTo(1);
        assertThat(login("viewer", viewerPassword, newIp()).getStatus()).as("other addresses").isEqualTo(200);
    }

    @Test
    void tryingManyNamesFromOneAddressIsBlocked() throws Exception {
        String ip = newIp();
        for (int i = 0; i < AuthService.ATTEMPTS_PER_IP; i++) {
            assertThat(login("name" + i, "wrong-password", ip).getStatus()).isEqualTo(401);
        }
        assertThat(login("another", "wrong-password", ip).getStatus()).isEqualTo(429);
    }

    @ParameterizedTest
    @CsvSource(value = {"{}", "not json", "[]", "{\"username\":\"viewer\"}",
            "{\"username\":\"a\\u0000b\",\"password\":\"x\"}"}, delimiter = ';')
    void badLoginBodiesAre400(String body) throws Exception {
        assertThat(send(withCsrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content(body))
                .getStatus()).isEqualTo(400);
    }

    @Test
    void responsesCarrySecurityHeadersAndNoCorsPermission() throws Exception {
        MockHttpServletResponse response = send(get("/api/health").header("Origin", "https://evil.example"));

        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Content-Security-Policy")).contains("default-src 'none'");
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isNull();
    }

    @Test
    void passwordsAreStoredAsBcrypt() {
        assertThat(jdbc.sql("SELECT password_hash FROM users WHERE is_demo").query(String.class).list())
                .hasSize(4).allSatisfy(hash -> assertThat(hash).startsWith("$2a$12$").hasSize(60));
    }
}
