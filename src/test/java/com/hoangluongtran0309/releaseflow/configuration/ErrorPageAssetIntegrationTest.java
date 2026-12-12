package com.hoangluongtran0309.releaseflow.configuration;

import com.hoangluongtran0309.releaseflow.account.RegistrationRequest;
import com.hoangluongtran0309.releaseflow.account.RegistrationService;
import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.servlet.resource.ResourceUrlEncodingFilter;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An error page links its assets by their content hash too (#120). The security chain and a
 * missing page answer with {@code sendError}, so the page is rendered in the container's error
 * dispatch, which only a real server makes: MockMvc never performs it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ErrorPageAssetIntegrationTest extends PostgreSqlIntegrationTest {

    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, String> cookies = new LinkedHashMap<>();

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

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
    void theLinksAreRewrittenByOneFilterInTheRequestAndTheErrorDispatch() {
        // Spring Boot registers none of its own beside ours, so no page is rewritten twice.
        assertThat(context.getBeansOfType(ResourceUrlEncodingFilter.class)).isEmpty();
        List<FilterRegistrationBean<?>> registrations = context.getBeansOfType(FilterRegistrationBean.class).values()
                .stream()
                .<FilterRegistrationBean<?>>map(registration -> registration)
                .filter(registration -> registration.getFilter() instanceof ResourceUrlEncodingFilter)
                .toList();
        assertThat(registrations).hasSize(1);
        Set<DispatcherType> dispatches = registrations.getFirst().determineDispatcherTypes();
        assertThat(dispatches).containsExactlyInAnyOrder(DispatcherType.REQUEST, DispatcherType.ERROR);
    }

    @Test
    void aMemberRefusedAnAdministratorPageGetsAPageWithHashedAssets() throws Exception {
        signInAsMember();

        HttpResponse<String> refused = send(get("/members"));

        assertThat(refused.statusCode()).isEqualTo(403);
        assertThat(refused.body()).contains("This page is not yours to open");
        assertLinksHashedAssets(refused.body());
    }

    @Test
    void aFormThatExpiredGetsAPageWithHashedAssets() throws Exception {
        signInAsMember();

        HttpResponse<String> expired = send(form("/projects", Map.of("_csrf", "stale", "name", "Website")));

        assertThat(expired.statusCode()).isEqualTo(403);
        assertThat(expired.body()).contains("This form is out of date");
        assertLinksHashedAssets(expired.body());
    }

    @Test
    void aMissingPageGetsAPageWithHashedAssets() throws Exception {
        signInAsMember();

        HttpResponse<String> missing = send(get("/no-such-page"));

        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("That page does not exist");
        assertLinksHashedAssets(missing.body());
    }

    private static void assertLinksHashedAssets(String page) {
        assertThat(page)
                .containsPattern("\"/css/application-[0-9a-f]{32}\\.css\"")
                .containsPattern("\"/js/app-[0-9a-f]{32}\\.js\"")
                .containsPattern("\"/webjars/alpinejs/[0-9.]+/dist/cdn\\.min-[0-9a-f]{32}\\.js\"")
                .doesNotContain("\"/css/application.css\"", "\"/js/app.js\"", "\"/webjars/alpinejs/dist/cdn.min.js\"");
    }

    private void signInAsMember() throws Exception {
        RegistrationRequest registration = new RegistrationRequest();
        registration.setOrganizationName("Acme");
        registration.setDisplayName("Owner");
        registration.setEmail("owner@example.com");
        registration.setPassword("owner-password");
        UUID organizationId = registrationService.register(registration).organizationId();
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

    private HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET().header("Accept", "text/html");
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
