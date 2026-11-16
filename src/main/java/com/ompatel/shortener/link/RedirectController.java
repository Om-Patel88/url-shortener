package com.ompatel.shortener.link;

import java.time.Instant;
import java.util.Optional;

import com.ompatel.shortener.click.ClickRecorder;
import com.ompatel.shortener.config.AppProperties;
import com.ompatel.shortener.web.ClientIp;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@Controller
public class RedirectController {

    private final LinkCache cache;
    private final ClickRecorder clicks;
    private final boolean trustForwardedHeaders;

    public RedirectController(LinkCache cache, ClickRecorder clicks, AppProperties props) {
        this.cache = cache;
        this.clicks = clicks;
        this.trustForwardedHeaders = props.trustForwardedHeaders();
    }

    // the pattern has no dot in it, so /index.html, /app.js etc. still go to static files
    @GetMapping("/{code:[A-Za-z0-9_-]{3,32}}")
    ResponseEntity<String> redirect(@PathVariable String code, HttpServletRequest request) {
        Optional<LinkCache.Target> found = cache.lookup(code);
        if (found.isEmpty()) {
            return page(HttpStatus.NOT_FOUND, "Link not found",
                    "There is no short link with that code. Check for typos.");
        }
        LinkCache.Target target = found.get();
        if (target.isExpired(Instant.now())) {
            return page(HttpStatus.GONE, "Link expired", "This short link has expired.");
        }

        // only queued here, the recorder writes it to the database later
        clicks.record(target.id(), ClientIp.of(request, trustForwardedHeaders),
                request.getHeader(HttpHeaders.USER_AGENT), request.getHeader(HttpHeaders.REFERER));

        // 302 instead of 301 so browsers do not cache it and every click reaches us
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, target.targetUrl())
                .cacheControl(CacheControl.noStore())
                .build();
    }

    private static ResponseEntity<String> page(HttpStatus status, String title, String message) {
        String html = """
                <!doctype html>
                <html lang="en">
                <head><meta charset="utf-8"><title>%s</title>
                <style>body{font-family:system-ui,sans-serif;max-width:32rem;margin:4rem auto;padding:0 1rem;color:#222}</style>
                </head>
                <body><h1>%s</h1><p>%s</p><p><a href="/">Make a new short link</a></p></body>
                </html>
                """.formatted(title, title, message);
        return ResponseEntity.status(status)
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(CacheControl.noStore())
                .body(html);
    }
}
