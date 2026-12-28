/*
 * Responsibility: keep the advisories that have no open-source fix on Spring Boot 3.5 unreachable.
 * Each one needs a specific Spring feature; this test fails the build if our code starts using it.
 */
package com.smartfactory.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class BannedSpringFeaturesTest {

    /** Feature (regular expression) -> the advisory that makes it unsafe on this version. */
    private static final Map<String, String> BANNED = Map.of(
            "XsltView", "CVE-2026-47884",
            "SseEmitter|ServerSentEvent|ServerResponse\\.sse|TEXT_EVENT_STREAM", "CVE-2026-59313, CVE-2026-47890",
            "EndpointRequest|PathRequest", "CVE-2026-59414",
            "@ModelAttribute|DataBinder", "CVE-2026-59282",
            "BindingResult|EscapedErrors", "CVE-2026-59281",
            "ELRequestMatcher", "CVE-2026-59273");

    @Test
    void mainCodeUsesNoFeatureWithAnUnfixedAdvisory() throws IOException {
        assertThat(violations(Path.of("src/main/java"))).isEmpty();
    }

    /** CVE-2026-47889 needs WebFlux on Jetty. */
    @Test
    void neitherWebFluxNorJettyIsOnTheClasspath() {
        for (String type : List.of("org.springframework.web.reactive.DispatcherHandler", "org.eclipse.jetty.server.Server")) {
            assertThat(isPresent(type)).as(type).isFalse();
        }
    }

    @Test
    void theCheckItselfDetectsAViolation() {
        assertThat(violationsIn("Example.java", "void save(@ModelAttribute Form form) {}")).hasSize(1);
    }

    private static List<String> violations(Path root) throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                found.addAll(violationsIn(file.toString(), Files.readString(file)));
            }
        }
        return found;
    }

    private static List<String> violationsIn(String name, String source) {
        return BANNED.entrySet().stream()
                .filter(b -> Pattern.compile(b.getKey()).matcher(source).find())
                .map(b -> name + " uses " + b.getKey() + " (" + b.getValue() + ")")
                .toList();
    }

    private static boolean isPresent(String type) {
        try {
            Class.forName(type, false, BannedSpringFeaturesTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
