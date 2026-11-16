package com.ompatel.shortener.link;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

import com.ompatel.shortener.config.AppProperties;
import com.ompatel.shortener.web.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Checks target URLs before they are stored. We never fetch the target, so
 * this only looks at the URL itself and does no DNS lookups.
 */
@Component
public class UrlValidator {

    static final int MAX_LENGTH = 2048;

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    // browsers treat hosts like 2130706433 or 0x7f000001 as IP addresses
    private static final Pattern NUMERIC_HOST = Pattern.compile("(0x[0-9a-f]+|\\d+)(\\.(0x[0-9a-f]+|\\d+))*");

    private final String ownHost;

    @Autowired
    public UrlValidator(AppProperties props) {
        this(URI.create(props.baseUrl()).getHost());
    }

    UrlValidator(String ownHost) {
        this.ownHost = ownHost == null ? null : ownHost.toLowerCase(Locale.ROOT);
    }

    /** Returns the cleaned up URL or throws a 400 with invalid_url. */
    public String validate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalid("URL is required");
        }
        String url = raw.trim();
        if (url.length() > MAX_LENGTH) {
            throw invalid("URL is longer than " + MAX_LENGTH + " characters");
        }

        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw invalid("That does not look like a valid URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw invalid("Only http and https URLs are allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw invalid("URL must have a host");
        }

        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }

        if (host.equals(ownHost)) {
            throw invalid("Links to this service are not allowed");
        }
        if (host.equals("localhost") || host.endsWith(".localhost")) {
            throw invalid("Links to localhost are not allowed");
        }
        if (isPrivateAddress(host)) {
            throw invalid("Links to private or loopback addresses are not allowed");
        }
        return url;
    }

    private static boolean isPrivateAddress(String host) {
        boolean ipv6 = host.contains(":");
        if (!ipv6 && !IPV4.matcher(host).matches()) {
            // a normal domain name, unless it is a number in disguise
            return NUMERIC_HOST.matcher(host).matches();
        }
        InetAddress addr;
        try {
            if (ipv6) {
                // with a colon in it Java parses this as an IPv6 literal, no DNS
                addr = InetAddress.getByName(host);
            } else {
                byte[] octets = new byte[4];
                String[] parts = host.split("\\.");
                for (int i = 0; i < 4; i++) {
                    int n = Integer.parseInt(parts[i]);
                    if (n > 255) {
                        return true;
                    }
                    octets[i] = (byte) n;
                }
                addr = InetAddress.getByAddress(octets);
            }
        } catch (UnknownHostException e) {
            return true;
        }
        if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()
                || addr.isAnyLocalAddress() || addr.isMulticastAddress()) {
            return true;
        }
        byte[] b = addr.getAddress();
        if (b.length == 16) {
            return (b[0] & 0xfe) == 0xfc; // fc00::/7 unique local
        }
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        return first == 0 || (first == 100 && second >= 64 && second <= 127); // 0/8 and carrier NAT 100.64/10
    }

    private static ApiException invalid(String message) {
        return ApiException.badRequest("invalid_url", message);
    }
}
