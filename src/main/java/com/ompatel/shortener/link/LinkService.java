package com.ompatel.shortener.link;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.ompatel.shortener.Sha256;
import com.ompatel.shortener.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class LinkService {

    private static final Logger log = LoggerFactory.getLogger(LinkService.class);

    static final Pattern ALIAS = Pattern.compile("[A-Za-z0-9_-]{3,32}");
    static final Set<String> RESERVED = Set.of(
            "api", "actuator", "stats", "index", "static", "assets", "favicon", "health",
            "admin", "about", "login", "logout", "signup", "app", "css", "js", "img", "images",
            "robots", "sitemap", "error", "links", "new", "help", "docs", "manage");
    private static final int MAX_CODE_ATTEMPTS = 5;

    public record CreatedLink(Link link, String manageToken) {
    }

    private final LinkRepository links;
    private final CodeGenerator codes;
    private final UrlValidator urlValidator;
    private final LinkCache cache;
    private final SecureRandom random = new SecureRandom();

    public LinkService(LinkRepository links, CodeGenerator codes, UrlValidator urlValidator, LinkCache cache) {
        this.links = links;
        this.codes = codes;
        this.urlValidator = urlValidator;
        this.cache = cache;
    }

    public CreatedLink create(String rawUrl, String alias, Integer expiresInDays) {
        String url = urlValidator.validate(rawUrl);
        if (expiresInDays != null && (expiresInDays < 1 || expiresInDays > 365)) {
            throw ApiException.badRequest("invalid_request", "expiresInDays must be between 1 and 365");
        }
        boolean custom = alias != null && !alias.isEmpty();
        if (custom) {
            validateAlias(alias);
        }

        String token = newToken();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant expiresAt = expiresInDays == null ? null : now.plus(Duration.ofDays(expiresInDays));

        Link link = custom
                ? insertWithAlias(alias, url, token, now, expiresAt)
                : insertWithGeneratedCode(url, token, now, expiresAt);
        // someone may have hit this code before it existed, drop the cached miss
        cache.invalidate(link.code());
        return new CreatedLink(link, token);
    }

    private Link insertWithAlias(String alias, String url, String token, Instant now, Instant expiresAt) {
        Link link = new Link(links.nextId(), alias, url, true, Sha256.hex(token), now, expiresAt);
        try {
            links.insert(link);
        } catch (DuplicateKeyException e) {
            // the unique constraint settles races between two people picking the same alias
            throw new ApiException(HttpStatus.CONFLICT, "alias_taken", "That alias is already taken");
        }
        return link;
    }

    private Link insertWithGeneratedCode(String url, String token, Instant now, Instant expiresAt) {
        // generated codes never collide with each other, but a custom alias can
        // happen to look exactly like one, so just move on to the next id
        for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
            long id = links.nextId();
            Link link = new Link(id, codes.encode(id), url, false, Sha256.hex(token), now, expiresAt);
            try {
                links.insert(link);
                return link;
            } catch (DuplicateKeyException e) {
                log.info("Generated code {} is taken by an alias, trying the next id", link.code());
            }
        }
        throw new IllegalStateException("Could not find a free code after " + MAX_CODE_ATTEMPTS + " attempts");
    }

    public Link get(String code) {
        return links.findByCode(code).orElseThrow(ApiException::notFound);
    }

    public long totalClicks(Link link) {
        return links.countClicks(link.id());
    }

    public void delete(String code, String manageToken) {
        Link link = get(code);
        if (manageToken == null || !tokenMatches(manageToken, link.manageTokenHash())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Wrong or missing manage token");
        }
        links.deleteById(link.id());
        cache.invalidate(code);
    }

    static void validateAlias(String alias) {
        if (!ALIAS.matcher(alias).matches()) {
            throw ApiException.badRequest("invalid_alias",
                    "Alias must be 3 to 32 characters of letters, digits, _ or -");
        }
        if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
            throw ApiException.badRequest("invalid_alias", "That alias is reserved");
        }
    }

    private static boolean tokenMatches(String given, String storedHash) {
        // compare the hashes in constant time so the check does not leak how much matched
        byte[] a = Sha256.hex(given).getBytes(StandardCharsets.US_ASCII);
        byte[] b = storedHash.getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(a, b);
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
