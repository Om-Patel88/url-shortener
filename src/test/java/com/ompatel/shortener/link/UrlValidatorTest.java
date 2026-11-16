package com.ompatel.shortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ompatel.shortener.web.ApiException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class UrlValidatorTest {

    private final UrlValidator validator = new UrlValidator("sho.rt");

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com",
            "http://example.com/some/path?q=1&b=2#frag",
            "HTTPS://Example.COM/Path",
            "https://sub.domain.co.uk:8443/x",
            "https://8.8.8.8/dns",
            "https://[2606:4700:4700::1111]/",
            "https://github.com/ompatel"
    })
    void acceptsNormalUrls(String url) {
        assertThat(validator.validate(url)).isEqualTo(url);
    }

    @Test
    void trimsWhitespace() {
        assertThat(validator.validate("  https://example.com/a \n")).isEqualTo("https://example.com/a");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "   ",
            "example.com",
            "ftp://example.com/file",
            "javascript:alert(1)",
            "mailto:someone@example.com",
            "https://",
            "http:///path-only",
            "https://exa mple.com",
            "https://sho.rt/abc1234",
            "https://SHO.RT./abc1234",
            "http://localhost:8080/",
            "http://api.localhost/",
            "http://127.0.0.1/",
            "http://127.1.2.3/",
            "http://10.0.0.5/",
            "http://192.168.1.1/admin",
            "http://172.16.0.1/",
            "http://169.254.169.254/latest/meta-data",
            "http://0.0.0.0/",
            "http://100.64.0.1/",
            "http://[::1]/",
            "http://[fd00::1]/",
            "http://[fe80::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://2130706433/",
            "http://0x7f000001/",
            "http://999.1.1.1/"
    })
    void rejectsBadUrls(String url) {
        assertThatThrownBy(() -> validator.validate(url))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo("invalid_url");
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> validator.validate(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsUrlsOverTheLengthLimit() {
        String longUrl = "https://example.com/" + "a".repeat(UrlValidator.MAX_LENGTH);
        assertThatThrownBy(() -> validator.validate(longUrl)).isInstanceOf(ApiException.class);
        String justFits = "https://example.com/" + "a".repeat(UrlValidator.MAX_LENGTH - 20);
        assertThat(validator.validate(justFits)).hasSize(UrlValidator.MAX_LENGTH);
    }
}
