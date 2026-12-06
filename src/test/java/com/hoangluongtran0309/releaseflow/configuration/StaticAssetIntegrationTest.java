package com.hoangluongtran0309.releaseflow.configuration;

import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.DigestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Static assets under content-hashed URLs (#120): only a hashed URL is cached, for a year and
 * immutable; the plain path, every page, and the API keep {@code no-store}; a stale hash of a
 * real asset gets its current file uncached, a trailing slash answers as the path without it,
 * and anything else is 404.
 */
class StaticAssetIntegrationTest extends PostgreSqlIntegrationTest {

    private static final String IMMUTABLE = "max-age=31536000, public, immutable";
    private static final Pattern ASSET = Pattern.compile("\"(/(?:css|js|svg|webjars)/[^\"#]+?)-([0-9a-f]{32})(\\.[a-z]+)(#[^\"]*)?\"");
    private static final String STALE = "0123456789abcdef0123456789abcdef";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void aPageLinksEveryAssetByItsContentHash() throws Exception {
        String login = page("/login");

        assertThat(login)
                .containsPattern("\"/css/application-[0-9a-f]{32}\\.css\"")
                .containsPattern("\"/js/app-[0-9a-f]{32}\\.js\"")
                .containsPattern("\"/webjars/alpinejs/[0-9.]+/dist/cdn\\.min-[0-9a-f]{32}\\.js\"")
                .containsPattern("\"/svg/releaseflow-logo-mark-[0-9a-f]{32}\\.svg\"")
                .containsPattern("\"/svg/releaseflow-logo-light-[0-9a-f]{32}\\.svg\"")
                .doesNotContain("\"/css/application.css\"", "\"/js/app.js\"", "\"/webjars/alpinejs/dist/cdn.min.js\"");
        // An icon from the sprite keeps its fragment after the hash.
        assertThat(page("/login?expired")).containsPattern("\"/svg/ui-icons-[0-9a-f]{32}\\.svg#[a-z]+\"");
    }

    @Test
    void aHashedAssetIsImmutableAndItsHashIsItsContent() throws Exception {
        List<Matcher> assets = assets(page("/login"));
        assertThat(assets).hasSizeGreaterThanOrEqualTo(5);

        for (Matcher asset : assets) {
            String url = asset.group(1) + "-" + asset.group(2) + asset.group(3);
            MockHttpServletResponse response = mockMvc.perform(get(url)).andReturn().getResponse();

            assertThat(response.getStatus()).as(url).isEqualTo(200);
            assertThat(response.getHeader("Cache-Control")).as(url).isEqualTo(IMMUTABLE);
            assertThat(response.getHeaderNames()).as(url).doesNotContain("Pragma", "Expires", "Last-Modified");
            // A changed file has another hash, so it is another URL.
            assertThat(DigestUtils.md5DigestAsHex(response.getContentAsByteArray())).as(url).isEqualTo(asset.group(2));
        }
    }

    @Test
    void thePlainPathStillAnswersAndIsNeverCached() throws Exception {
        for (String plain : List.of("/css/application.css", "/js/app.js", "/svg/ui-icons.svg", "/webjars/alpinejs/dist/cdn.min.js")) {
            MockHttpServletResponse response = mockMvc.perform(get(plain)).andReturn().getResponse();

            assertThat(response.getStatus()).as(plain).isEqualTo(200);
            assertThat(response.getHeader("Cache-Control")).as(plain).contains("no-store");
            assertThat(response.getHeaderNames()).as(plain).doesNotContain("Last-Modified");
        }
    }

    @Test
    void aStaleHashOfARealAssetGetsTheCurrentFileUncached() throws Exception {
        for (Matcher asset : assets(page("/login"))) {
            String current = asset.group(1) + "-" + asset.group(2) + asset.group(3);
            String stale = asset.group(1) + "-" + STALE + asset.group(3);
            byte[] body = mockMvc.perform(get(current)).andReturn().getResponse().getContentAsByteArray();

            MockHttpServletResponse response = mockMvc.perform(get(stale)).andReturn().getResponse();

            assertThat(response.getStatus()).as(stale).isEqualTo(200);
            assertThat(response.getHeader("Cache-Control")).as(stale).isEqualTo("no-store");
            assertThat(response.getContentAsByteArray()).as(stale).isEqualTo(body);
        }
    }

    @Test
    void aTrailingSlashAnswersAsThePathWithoutIt() throws Exception {
        for (Matcher asset : assets(page("/login"))) {
            String hashed = asset.group(1) + "-" + asset.group(2) + asset.group(3);
            String stale = asset.group(1) + "-" + STALE + asset.group(3);
            String plain = asset.group(1) + asset.group(3);
            for (String path : List.of(hashed, stale, plain)) {
                MockHttpServletResponse without = mockMvc.perform(get(path)).andReturn().getResponse();
                MockHttpServletResponse with = mockMvc.perform(get(path + "/")).andReturn().getResponse();

                assertThat(with.getStatus()).as(path + "/").isEqualTo(200);
                assertThat(with.getHeader("Cache-Control")).as(path + "/").isEqualTo(without.getHeader("Cache-Control"));
                assertThat(with.getContentAsByteArray()).as(path + "/").isEqualTo(without.getContentAsByteArray());
            }
        }
        assertThat(mockMvc.perform(get("/css/missing-" + STALE + ".css/")).andReturn().getResponse().getStatus())
                .isEqualTo(404);
    }

    @Test
    void anythingButTheHashedFormOfARealAssetIsNotFound() throws Exception {
        for (String path : List.of(
                "/css/application-0123.css",
                "/css/application-" + STALE.toUpperCase() + ".css",
                "/css/application-" + STALE + "0.css",
                "/css/application-" + STALE + ".js",
                "/css/missing-" + STALE + ".css",
                "/svg/ui-icons-" + STALE + ".css",
                "/js/app.js-" + STALE,
                "/webjars/alpinejs/dist/missing-" + STALE + ".js")) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(404);
        }
    }

    @Test
    void pagesAndTheApiAreNeverCached() throws Exception {
        for (String path : List.of("/login", "/register", "/api/status")) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getHeader("Cache-Control"))
                    .as(path).contains("no-store");
        }
    }

    private String page(String path) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get(path)).andReturn().getResponse();
        assertThat(response.getStatus()).as(path).isEqualTo(200);
        return response.getContentAsString();
    }

    // Every distinct hashed asset a page links, without its fragment.
    private static List<Matcher> assets(String html) {
        List<Matcher> found = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        Matcher matcher = ASSET.matcher(html);
        while (matcher.find()) {
            String url = matcher.group(1) + matcher.group(2) + matcher.group(3);
            if (!seen.contains(url)) {
                seen.add(url);
                found.add(ASSET.matcher(matcher.group()));
                found.getLast().find();
            }
        }
        return found;
    }
}
