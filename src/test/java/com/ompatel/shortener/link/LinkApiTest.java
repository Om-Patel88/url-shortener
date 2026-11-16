package com.ompatel.shortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

import com.jayway.jsonpath.DocumentContext;
import com.ompatel.shortener.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class LinkApiTest extends IntegrationTest {

    private ResultActions postJson(String json) throws Exception {
        return mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void createReturnsTheNewLink() throws Exception {
        postJson("{\"url\":\"  https://example.com/hello?x=1  \"}")
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.code").value(matchesPattern("[0-9A-Za-z]{7}")))
                .andExpect(jsonPath("$.shortUrl").value(matchesPattern("https://sho\\.rt/[0-9A-Za-z]{7}")))
                .andExpect(jsonPath("$.targetUrl").value("https://example.com/hello?x=1"))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern("\\d{4}-\\d{2}-\\d{2}T.*Z")))
                .andExpect(jsonPath("$.expiresAt").value(nullValue()))
                .andExpect(jsonPath("$.manageToken").value(matchesPattern("[0-9a-f]{64}")));
    }

    @Test
    void expiryIsSetFromExpiresInDays() throws Exception {
        DocumentContext link = createLink("{\"url\":\"https://example.com\",\"expiresInDays\":7}");
        Instant created = Instant.parse(link.read("$.createdAt"));
        Instant expires = Instant.parse(link.read("$.expiresAt"));
        assertThat(Duration.between(created, expires)).isEqualTo(Duration.ofDays(7));
    }

    @Test
    void manageTokenIsNotStoredInPlainText() throws Exception {
        DocumentContext link = createLink();
        String stored = jdbc.sql("select manage_token from links where code = ?")
                .param(link.read("$.code", String.class)).query(String.class).single();
        assertThat(stored).hasSize(64).isNotEqualTo(link.read("$.manageToken"));
    }

    @Test
    void getReturnsTheLinkWithClickCount() throws Exception {
        DocumentContext link = createLink();
        String code = link.read("$.code");
        mvc.perform(get("/api/links/" + code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.targetUrl").value(link.read("$.targetUrl", String.class)))
                .andExpect(jsonPath("$.totalClicks").value(0))
                .andExpect(jsonPath("$.manageToken").doesNotExist());
    }

    @Test
    void unknownCodeIs404Json() throws Exception {
        mvc.perform(get("/api/links/nope-" + unique("x")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));
        mvc.perform(get("/api/links/" + unique("x") + "/stats"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));
    }

    @Test
    void customAliasIsUsedAndDuplicatesAreRejected() throws Exception {
        String alias = unique("My_Alias");
        postJson("{\"url\":\"https://example.com/a\",\"alias\":\"" + alias + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(alias))
                .andExpect(jsonPath("$.shortUrl").value("https://sho.rt/" + alias));

        postJson("{\"url\":\"https://example.com/b\",\"alias\":\"" + alias + "\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("alias_taken"));

        // aliases are case sensitive
        postJson("{\"url\":\"https://example.com/c\",\"alias\":\"" + alias.toUpperCase() + "\"}")
                .andExpect(status().isCreated());
    }

    @Test
    void emptyAliasMeansGenerateOne() throws Exception {
        postJson("{\"url\":\"https://example.com\",\"alias\":\"\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(matchesPattern("[0-9A-Za-z]{7}")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"api", "API", "admin", "stats", "favicon", "ab", "has space", "dots.not.ok",
            "slash/no", "emojié", "this-alias-is-way-too-long-for-the-limit"})
    void badAliasesAre400(String alias) throws Exception {
        postJson("{\"url\":\"https://example.com\",\"alias\":\"" + alias + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_alias"))
                .andExpect(jsonPath("$.message").isString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"url\":\"\"}", "{}", "{\"url\":\"ftp://example.com\"}",
            "{\"url\":\"http://localhost/x\"}", "{\"url\":\"http://192.168.0.1\"}",
            "{\"url\":\"https://sho.rt/abcdefg\"}", "{\"url\":\"not a url\"}"})
    void badUrlsAre400(String json) throws Exception {
        postJson(json)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_url"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"url\":\"https://example.com\",\"expiresInDays\":0}",
            "{\"url\":\"https://example.com\",\"expiresInDays\":366}",
            "{\"url\":\"https://example.com\",\"expiresInDays\":\"soon\"}",
            "{not json", ""})
    void malformedRequestsAre400(String json) throws Exception {
        postJson(json)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_request"));
    }

    @Test
    void deleteNeedsTheRightToken() throws Exception {
        DocumentContext link = createLink();
        String code = link.read("$.code");
        String token = link.read("$.manageToken");

        // make sure the link is in the redirect cache before deleting it
        mvc.perform(get("/" + code)).andExpect(status().isFound());

        mvc.perform(delete("/api/links/" + code))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("forbidden"));
        mvc.perform(delete("/api/links/" + code).header("X-Manage-Token", "0".repeat(64)))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/links/" + code).header("X-Manage-Token", token))
                .andExpect(status().isNoContent());

        mvc.perform(get("/" + code)).andExpect(status().isNotFound());
        mvc.perform(get("/api/links/" + code)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/links/" + code).header("X-Manage-Token", token))
                .andExpect(status().isNotFound());
    }
}
