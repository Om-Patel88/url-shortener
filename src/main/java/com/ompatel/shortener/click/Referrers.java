package com.ompatel.shortener.click;

import java.net.URI;
import java.util.Locale;

public final class Referrers {

    static final int MAX_LENGTH = 255;

    private Referrers() {
    }

    /** Host part of a Referer header, lowercased, or null if there is none. */
    public static String host(String referer) {
        if (referer == null || referer.isBlank()) {
            return null;
        }
        String host;
        try {
            host = URI.create(referer.trim()).getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (host == null || host.isEmpty()) {
            return null;
        }
        host = host.toLowerCase(Locale.ROOT);
        return host.length() > MAX_LENGTH ? host.substring(0, MAX_LENGTH) : host;
    }
}
