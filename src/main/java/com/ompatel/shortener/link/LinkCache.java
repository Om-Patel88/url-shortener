package com.ompatel.shortener.link;

import java.time.Instant;
import java.util.Optional;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.ompatel.shortener.config.AppProperties;
import org.springframework.stereotype.Component;

/**
 * Keeps recently used codes in memory so redirects usually skip the database.
 * Unknown codes are cached too (as an empty Optional) but only briefly, so
 * someone trying random codes does not cause a query for each one.
 */
@Component
public class LinkCache {

    public record Target(long id, String targetUrl, Instant expiresAt) {

        public boolean isExpired(Instant now) {
            return expiresAt != null && !expiresAt.isAfter(now);
        }
    }

    private final Cache<String, Optional<Target>> cache;
    private final LinkRepository links;

    public LinkCache(LinkRepository links, AppProperties props) {
        this.links = links;
        AppProperties.Cache config = props.cache();
        this.cache = Caffeine.newBuilder()
                .maximumSize(config.maxSize())
                .expireAfter(Expiry.creating((String code, Optional<Target> value) ->
                        value.isPresent() ? config.ttl() : config.missTtl()))
                .build();
    }

    public Optional<Target> lookup(String code) {
        return cache.get(code, c -> links.findByCode(c)
                .map(link -> new Target(link.id(), link.targetUrl(), link.expiresAt())));
    }

    public void invalidate(String code) {
        cache.invalidate(code);
    }
}
