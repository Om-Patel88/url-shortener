package com.ompatel.shortener.click;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReferrersTest {

    @Test
    void keepsOnlyTheLowercasedHost() {
        assertThat(Referrers.host("https://github.com/ompatel/url-shortener?tab=readme")).isEqualTo("github.com");
        assertThat(Referrers.host("https://News.YCombinator.com/item?id=1")).isEqualTo("news.ycombinator.com");
        assertThat(Referrers.host("http://www.reddit.com:8080/r/java")).isEqualTo("www.reddit.com");
        assertThat(Referrers.host("  https://t.co/abc  ")).isEqualTo("t.co");
    }

    @Test
    void returnsNullWhenMissingOrUnparsable() {
        assertThat(Referrers.host(null)).isNull();
        assertThat(Referrers.host("")).isNull();
        assertThat(Referrers.host("not a url at all")).isNull();
        assertThat(Referrers.host("android-app://com.slack")).isEqualTo("com.slack");
        assertThat(Referrers.host("/relative/path")).isNull();
        assertThat(Referrers.host("http://%zz")).isNull();
    }

    @Test
    void truncatesVeryLongHosts() {
        String host = "a".repeat(300) + ".com";
        assertThat(Referrers.host("https://" + host + "/")).hasSize(255);
    }
}
