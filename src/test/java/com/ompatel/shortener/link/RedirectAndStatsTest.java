package com.ompatel.shortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.ompatel.shortener.IntegrationTest;
import com.ompatel.shortener.click.ClickRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

class RedirectAndStatsTest extends IntegrationTest {

    private static final String FIREFOX_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:132.0) Gecko/20100101 Firefox/132.0";
    private static final String SAFARI_IPHONE =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";

    @Autowired
    ClickRecorder clickRecorder;

    @Autowired
    LinkCache linkCache;

    @Autowired
    CodeGenerator codes;

    @Autowired
    ExpiredLinkCleanup cleanup;

    @Test
    void redirectsWith302AndNoStore() throws Exception {
        DocumentContext link = createLink();
        mvc.perform(get("/" + link.read("$.code")))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", link.read("$.targetUrl", String.class)))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void unknownCodeGivesA404Page() throws Exception {
        mvc.perform(get("/" + unique("missing")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("Link not found")));
    }

    @Test
    void cachedMissIsClearedWhenTheAliasIsCreated() throws Exception {
        String alias = unique("later");
        mvc.perform(get("/" + alias)).andExpect(status().isNotFound());
        createLink("{\"url\":\"https://example.com/later\",\"alias\":\"" + alias + "\"}");
        mvc.perform(get("/" + alias)).andExpect(status().isFound());
    }

    @Test
    void expiredLinkGives410() throws Exception {
        String code = createLink("{\"url\":\"https://example.com/old\",\"expiresInDays\":1}").read("$.code");
        mvc.perform(get("/" + code)).andExpect(status().isFound());

        jdbc.sql("update links set expires_at = now() - interval '1 minute' where code = ?").param(code).update();
        linkCache.invalidate(code);

        mvc.perform(get("/" + code))
                .andExpect(status().isGone())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("expired")));
    }

    @Test
    void cleanupDeletesLinksExpiredOverAMonthAgo() throws Exception {
        String old = createLink("{\"url\":\"https://example.com/a\",\"expiresInDays\":1}").read("$.code");
        String recent = createLink("{\"url\":\"https://example.com/b\",\"expiresInDays\":1}").read("$.code");
        jdbc.sql("update links set expires_at = now() - interval '31 days' where code = ?").param(old).update();
        jdbc.sql("update links set expires_at = now() - interval '2 days' where code = ?").param(recent).update();

        assertThat(cleanup.deleteOldExpiredLinks()).isGreaterThanOrEqualTo(1);

        assertThat(countLinks(old)).isZero();
        assertThat(countLinks(recent)).isOne();
    }

    @Test
    void clicksShowUpInStats() throws Exception {
        DocumentContext link = createLink();
        String code = link.read("$.code");

        mvc.perform(get("/" + code).header("User-Agent", FIREFOX_WINDOWS)
                        .header("Referer", "https://GitHub.com/ompatel/url-shortener"))
                .andExpect(status().isFound());
        mvc.perform(get("/" + code).header("User-Agent", FIREFOX_WINDOWS)
                        .header("Referer", "https://github.com/somewhere/else"))
                .andExpect(status().isFound());
        mvc.perform(get("/" + code).header("User-Agent", SAFARI_IPHONE)
                        .with(r -> { r.setRemoteAddr("203.0.113.7"); return r; }))
                .andExpect(status().isFound());

        // nothing is written until the recorder flushes
        clickRecorder.flush();

        String body = mvc.perform(get("/api/links/" + code + "/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.totalClicks").value(3))
                .andExpect(jsonPath("$.uniqueVisitors").value(2))
                .andExpect(jsonPath("$.referrers[0].name").value("github.com"))
                .andExpect(jsonPath("$.referrers[0].clicks").value(2))
                .andExpect(jsonPath("$.referrers[1].name").value("direct"))
                .andExpect(jsonPath("$.referrers[1].clicks").value(1))
                .andExpect(jsonPath("$.browsers[0].name").value("Firefox"))
                .andExpect(jsonPath("$.browsers[0].clicks").value(2))
                .andExpect(jsonPath("$.browsers[1].name").value("Safari"))
                .andExpect(jsonPath("$.devices[0].name").value("desktop"))
                .andExpect(jsonPath("$.devices[0].clicks").value(2))
                .andExpect(jsonPath("$.devices[1].name").value("mobile"))
                .andExpect(jsonPath("$.devices[1].clicks").value(1))
                .andReturn().getResponse().getContentAsString();

        List<Map<String, Object>> daily = JsonPath.read(body, "$.daily");
        assertThat(daily).hasSize(30);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        assertThat(daily.get(0).get("date")).isEqualTo(today.minusDays(29).toString());
        assertThat(daily.get(29).get("date")).isEqualTo(today.toString());
        assertThat(((Number) daily.get(29).get("clicks")).intValue()).isEqualTo(3);
        for (int i = 0; i < 29; i++) {
            assertThat(((Number) daily.get(i).get("clicks")).intValue()).isZero();
        }

        mvc.perform(get("/api/links/" + code)).andExpect(jsonPath("$.totalClicks").value(3));

        // the raw IP is never stored, only the salted hash
        List<String> hashes = jdbc.sql("select visitor_hash from clicks c join links l on l.id = c.link_id where l.code = ?")
                .param(code).query(String.class).list();
        assertThat(hashes).allMatch(h -> h.matches("[0-9a-f]{16}"));
    }

    @Test
    void statsWindowCanBeChanged() throws Exception {
        String code = createLink().read("$.code");
        mvc.perform(get("/api/links/" + code + "/stats").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily.length()").value(7))
                .andExpect(jsonPath("$.totalClicks").value(0))
                .andExpect(jsonPath("$.referrers.length()").value(0));
        for (String bad : new String[] {"0", "91", "abc"}) {
            mvc.perform(get("/api/links/" + code + "/stats").param("days", bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("invalid_request"));
        }
    }

    @Test
    void clickForDeletedLinkDoesNotLoseTheRestOfTheBatch() throws Exception {
        String code = createLink().read("$.code");
        long id = jdbc.sql("select id from links where code = ?").param(code).query(Long.class).single();

        clickRecorder.record(Long.MAX_VALUE, "198.51.100.1", FIREFOX_WINDOWS, null);
        clickRecorder.record(id, "198.51.100.1", FIREFOX_WINDOWS, null);
        clickRecorder.flush();

        assertThat(jdbc.sql("select count(*) from clicks where link_id = ?").param(id).query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void generatedCodeThatClashesWithAnAliasMovesToTheNextId() throws Exception {
        long current = jdbc.sql("select nextval('link_id_seq')").query(Long.class).single();
        String clash = codes.encode(current + 1);
        // squat on the code the next generated link would get
        jdbc.sql("""
                insert into links (id, code, target_url, custom_alias, manage_token)
                values (?, ?, 'https://example.com/squatter', true, ?)
                """).params(current, clash, "0".repeat(64)).update();

        String code = createLink().read("$.code");

        assertThat(code).isNotEqualTo(clash).isEqualTo(codes.encode(current + 2));
    }

    @Test
    void concurrentCreatesGetDistinctCodes() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                String json = "{\"url\":\"https://example.com/concurrent/" + i + "\"}";
                futures.add(pool.submit(() -> {
                    String body = mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON).content(json))
                            .andExpect(status().isCreated())
                            .andReturn().getResponse().getContentAsString();
                    return JsonPath.read(body, "$.code");
                }));
            }
            Set<String> seen = new HashSet<>();
            for (Future<String> f : futures) {
                seen.add(f.get());
            }
            assertThat(seen).hasSize(50);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void staticFilesAreNotTreatedAsCodes() throws Exception {
        // a dot is not allowed in codes, so this never reaches the redirect handler
        mvc.perform(get("/does-not-exist.js")).andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("Location"));
    }

    private long countLinks(String code) {
        return jdbc.sql("select count(*) from links where code = ?").param(code).query(Long.class).single();
    }
}
