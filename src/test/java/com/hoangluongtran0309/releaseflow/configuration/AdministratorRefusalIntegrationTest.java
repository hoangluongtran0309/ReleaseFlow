package com.hoangluongtran0309.releaseflow.configuration;

import com.hoangluongtran0309.releaseflow.account.OutputLanguageService;
import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A member a service refuses gets exactly what the URL rule gives (#159), on a real Tomcat so
 * the browser's error page is rendered as it is served. The URL rule keeps a member from every
 * administrator path, so the service's own refusal is reached through {@link ServiceOnly}: a
 * controller of this test alone, on paths no URL rule restricts, calling the same write as
 * the administrator path beside it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AdministratorRefusalIntegrationTest.ServiceOnly.class)
class AdministratorRefusalIntegrationTest extends PostgreSqlIntegrationTest {

    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, String> cookies = new LinkedHashMap<>();

    @LocalServerPort
    private int port;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private UUID organizationId;

    /**
     * The output-language write behind paths only this test has, which every signed-in person
     * may reach: only the service stands between a member and the change. Nested in the test,
     * so no other test's context scans it.
     */
    @Controller
    static class ServiceOnly {

        private final OutputLanguageService outputLanguageService;

        ServiceOnly(OutputLanguageService outputLanguageService) {
            this.outputLanguageService = outputLanguageService;
        }

        @PutMapping("/api/test/organization/output-language")
        @ResponseBody
        Object changeFromApi(@AuthenticationPrincipal ReleaseFlowPrincipal principal, @RequestBody Map<String, String> body) {
            return outputLanguageService.change(principal, body.get("outputLanguage"));
        }

        @PostMapping("/test/organization/output-language")
        String changeFromPage(@AuthenticationPrincipal ReleaseFlowPrincipal principal, @RequestParam String outputLanguage) {
            outputLanguageService.change(principal, outputLanguage);
            return "redirect:/projects";
        }
    }

    @BeforeEach
    @AfterEach
    void clearDatabase() {
        jdbcTemplate.update("DELETE FROM organization_invitations");
        jdbcTemplate.execute("TRUNCATE change_reviews");
        jdbcTemplate.update("DELETE FROM app_users");
        deleteOrganizationSettings();
        jdbcTemplate.update("DELETE FROM organizations");
    }

    @Test
    void anApiCallerARefusingServiceAnswersGetsWhatTheUrlRuleGives() throws Exception {
        signInAsMember();
        JsonNode csrf = JSON.readTree(send(get("/api/csrf").header("Accept", "application/json")).body());

        HttpResponse<String> byUrl = send(apiPut("/api/organization/output-language", csrf));
        HttpResponse<String> byService = send(apiPut("/api/test/organization/output-language", csrf));

        assertThat(byUrl.statusCode()).isEqualTo(403);
        assertThat(byService.statusCode()).isEqualTo(byUrl.statusCode());
        assertThat(byService.headers().firstValue("Content-Type"))
                .isEqualTo(byUrl.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(JSON.readTree(byUrl.body()).path("code").asString()).isEqualTo("access_denied");
        // The Problem Details name no address, so the two bodies are the same, byte for byte.
        assertThat(byService.body()).isEqualTo(byUrl.body());
        assertThat(outputLanguage()).isEqualTo("en");
    }

    @Test
    void aBrowserARefusingServiceAnswersGetsTheSamePageAsTheUrlRuleGives() throws Exception {
        signInAsMember();
        String token = csrf(send(get("/projects")));

        HttpResponse<String> byUrl = send(form("/organization/output-language",
                Map.of("_csrf", token, "outputLanguage", "vi")));
        HttpResponse<String> byService = send(form("/test/organization/output-language",
                Map.of("_csrf", token, "outputLanguage", "vi")));

        assertThat(byUrl.statusCode()).isEqualTo(403);
        assertThat(byService.statusCode()).isEqualTo(byUrl.statusCode());
        assertThat(byService.headers().firstValue("Content-Type")).isEqualTo(byUrl.headers().firstValue("Content-Type"));
        assertThat(byUrl.body()).contains("This page is not yours to open");
        // The page prints the address the browser asked for; everything else is the same.
        assertThat(byService.body().replace("/test/organization/output-language", "/organization/output-language"))
                .isEqualTo(byUrl.body());
        assertThat(outputLanguage()).isEqualTo("en");
    }

    private void signInAsMember() throws Exception {
        RegistrationRequest registration = new RegistrationRequest();
        registration.setOrganizationName("Acme");
        registration.setDisplayName("Owner");
        registration.setEmail("owner@example.com");
        registration.setPassword("owner-password");
        organizationId = registrationService.register(registration).organizationId();
        jdbcTemplate.update("""
                INSERT INTO app_users (id, organization_id, email, password_hash, display_name, role, created_at)
                VALUES (?, ?, 'member@example.com', ?, 'Member', 'MEMBER', now())
                """, UUID.randomUUID(), organizationId, passwordEncoder.encode("member-password"));
        HttpResponse<String> signInPage = send(get("/login?lang=en"));
        HttpResponse<String> signedIn = send(form("/login", Map.of("_csrf", csrf(signInPage),
                "email", "member@example.com", "password", "member-password")));
        assertThat(signedIn.statusCode()).isEqualTo(302);
        assertThat(signedIn.headers().firstValue("Location")).hasValueSatisfying(location ->
                assertThat(location).doesNotContain("error"));
    }

    private String outputLanguage() {
        return jdbcTemplate.queryForObject("SELECT output_language FROM organizations WHERE id = ?", String.class,
                organizationId);
    }

    private HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().header("Accept", "text/html");
    }

    private HttpRequest.Builder apiPut(String path, JsonNode csrf) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header(csrf.path("headerName").asString(), csrf.path("token").asString())
                .PUT(HttpRequest.BodyPublishers.ofString("{\"outputLanguage\":\"vi\"}"));
    }

    private HttpRequest.Builder form(String path, Map<String, String> fields) {
        String body = fields.entrySet().stream()
                .map(field -> field.getKey() + "=" + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", "text/html")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
    }

    /** Sends as one browser would, keeping the cookies it was given. */
    private HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        if (!cookies.isEmpty()) {
            request.header("Cookie", cookies.entrySet().stream()
                    .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                    .collect(Collectors.joining("; ")));
        }
        HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        for (String header : response.headers().allValues("Set-Cookie")) {
            String pair = header.split(";", 2)[0];
            cookies.put(pair.substring(0, pair.indexOf('=')), pair.substring(pair.indexOf('=') + 1));
        }
        return response;
    }

    private static String csrf(HttpResponse<String> page) {
        Matcher matched = CSRF.matcher(page.body());
        assertThat(matched.find()).as("a CSRF field on the page").isTrue();
        return matched.group(1);
    }
}
