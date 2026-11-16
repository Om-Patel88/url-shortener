package com.ompatel.shortener.click;

import java.util.List;
import java.util.Locale;

/**
 * Rough browser and device detection from the User-Agent header. It only has
 * to be good enough for a stats page, so a few substring checks will do. The
 * order matters: Edge and Opera user agents also say "Chrome", and Chrome
 * says "Safari".
 */
public final class UserAgentClassifier {

    public record Result(String browser, String device) {
    }

    private static final List<String> BOT_MARKERS = List.of(
            "bot", "crawler", "spider", "slurp", "facebookexternalhit", "embedly", "preview",
            "curl/", "wget/", "python-requests", "httpclient", "go-http-client", "okhttp", "headless");

    private UserAgentClassifier() {
    }

    public static Result classify(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return new Result("Other", "desktop");
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        if (BOT_MARKERS.stream().anyMatch(ua::contains)) {
            return new Result("Bot", "bot");
        }
        return new Result(browser(ua), device(ua));
    }

    private static String browser(String ua) {
        if (ua.contains("edg/") || ua.contains("edge/") || ua.contains("edga/") || ua.contains("edgios/")) {
            return "Edge";
        }
        if (ua.contains("opr/") || ua.contains("opera")) {
            return "Opera";
        }
        if (ua.contains("firefox/") || ua.contains("fxios/")) {
            return "Firefox";
        }
        if (ua.contains("chrome/") || ua.contains("crios/") || ua.contains("chromium/")) {
            return "Chrome";
        }
        if (ua.contains("safari/")) {
            return "Safari";
        }
        return "Other";
    }

    private static String device(String ua) {
        // Android tablets leave "mobile" out of the user agent
        if (ua.contains("ipad") || ua.contains("tablet") || (ua.contains("android") && !ua.contains("mobile"))) {
            return "tablet";
        }
        if (ua.contains("mobi") || ua.contains("iphone") || ua.contains("ipod") || ua.contains("android")) {
            return "mobile";
        }
        return "desktop";
    }
}
