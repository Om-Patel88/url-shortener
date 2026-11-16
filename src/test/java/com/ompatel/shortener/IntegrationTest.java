package com.ompatel.shortener;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.ThreadLocalRandom;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Shared setup so the integration test classes reuse one Spring context.
 * Rate limits are raised here so they never get in the way; RateLimitTest
 * runs with the real limits in its own context.
 */
@SpringBootTest(properties = {
        "app.base-url=https://sho.rt",
        "app.rate-limit.create-capacity=100000",
        "app.rate-limit.create-refill-per-minute=100000",
        "app.rate-limit.api-capacity=100000",
        "app.rate-limit.api-refill-per-minute=100000"
})
@AutoConfigureMockMvc
@Import(EmbeddedPostgresConfig.class)
public abstract class IntegrationTest {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcClient jdbc;

    /** Tests share one database, so anything with a fixed name gets a random suffix. */
    protected static String unique(String prefix) {
        return prefix + "-" + Long.toString(ThreadLocalRandom.current().nextLong(1L << 40), 36);
    }

    protected DocumentContext createLink(String json) throws Exception {
        String body = mvc.perform(post("/api/links").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.parse(body);
    }

    protected DocumentContext createLink() throws Exception {
        return createLink("{\"url\":\"https://example.com/" + unique("page") + "\"}");
    }
}
