package com.ompatel.shortener.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.ompatel.shortener.EmbeddedPostgresConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(properties = {
        "app.rate-limit.create-capacity=3",
        "app.rate-limit.create-refill-per-minute=1",
        "app.rate-limit.api-capacity=5",
        "app.rate-limit.api-refill-per-minute=5"
})
@AutoConfigureMockMvc
@Import(EmbeddedPostgresConfig.class)
class RateLimitTest {

    @Autowired
    MockMvc mvc;

    private static RequestPostProcessor from(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private static MockHttpServletRequestBuilder create() {
        return post("/api/links").contentType(MediaType.APPLICATION_JSON).content("{\"url\":\"https://example.com\"}");
    }

    @Test
    void createIsLimitedAfterTheBurst() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(create().with(from("10.20.0.1"))).andExpect(status().isCreated());
        }
        String retryAfter = mvc.perform(create().with(from("10.20.0.1")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.error").value("rate_limited"))
                .andReturn().getResponse().getHeader("Retry-After");
        // one token per minute, so the wait is somewhere up to a minute
        assertThat(Integer.parseInt(retryAfter)).isBetween(1, 60);

        // another client is not affected
        mvc.perform(create().with(from("10.20.0.2"))).andExpect(status().isCreated());
    }

    @Test
    void forwardedHeaderIsIgnoredByDefault() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(create().with(from("10.30.0.1")).header("X-Forwarded-For", "1.1.1." + i))
                    .andExpect(status().isCreated());
        }
        mvc.perform(create().with(from("10.30.0.1")).header("X-Forwarded-For", "9.9.9.9"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void otherApiCallsHaveTheirOwnBucket() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(get("/api/links/unknown123").with(from("10.40.0.1"))).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/links/unknown123").with(from("10.40.0.1")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        // the create bucket is separate
        mvc.perform(create().with(from("10.40.0.1"))).andExpect(status().isCreated());
    }

    @Test
    void redirectsAreNotLimited() throws Exception {
        String body = mvc.perform(create().with(from("10.50.0.1")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String code = JsonPath.read(body, "$.code");
        for (int i = 0; i < 30; i++) {
            mvc.perform(get("/" + code).with(from("10.50.0.1"))).andExpect(status().isFound());
        }
    }
}
