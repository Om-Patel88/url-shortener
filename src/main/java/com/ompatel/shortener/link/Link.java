package com.ompatel.shortener.link;

import java.time.Instant;

public record Link(
        long id,
        String code,
        String targetUrl,
        boolean customAlias,
        String manageTokenHash,
        Instant createdAt,
        Instant expiresAt) {

    public boolean isExpired(Instant now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }
}
