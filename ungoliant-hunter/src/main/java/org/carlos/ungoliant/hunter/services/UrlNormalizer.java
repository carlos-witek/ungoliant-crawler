package org.carlos.ungoliant.hunter.services;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;

/**
 * Turns a raw URL into the canonical form used for fetching and de-duplication:
 * http/https only, lower-case scheme and host, no fragment, "/" for an empty
 * path, and non-ASCII characters percent-encoded. Anything else is rejected.
 */
@Slf4j
public final class UrlNormalizer {

    private UrlNormalizer() {}

    public static Optional<URI> normalize(final String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String text = raw.strip();
        final int hash = text.indexOf('#');
        if (hash >= 0) {
            text = text.substring(0, hash);
        }
        try {
            final URI uri = toUri(text);
            final String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                return Optional.empty();
            }
            if (uri.getHost() == null) {
                log.debug("Dropping link with no usable host: {}", raw);
                return Optional.empty();
            }
            final String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            final String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            final URI normalized = new URI(
                scheme + "://" + uri.getRawAuthority().toLowerCase(Locale.ROOT) + path + query
            );
            // Percent-encode any non-ASCII characters (e.g. "/café" -> "/caf%C3%A9") so the
            // URL is safe to fetch.
            return Optional.of(URI.create(normalized.toASCIIString()));
        } catch (final URISyntaxException | IllegalArgumentException e) {
            log.debug("Dropping unparseable link {}: {}", raw, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Parses {@code text} as a URI the way a browser would: characters that
     * {@code java.net.URI} rejects (spaces, {@code | { } ^ " < > \ `}, a {@code %}
     * not starting an escape) are percent-encoded first, and an internationalised
     * host name is converted to its ASCII (punycode) form.
     */
    private static URI toUri(final String text) throws URISyntaxException {
        URI uri = new URI(encodeIllegalCharacters(text));
        if (uri.getHost() == null && uri.getRawAuthority() != null) {
            final String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            final String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            uri = new URI(
                uri.getScheme() + "://" + IDN.toASCII(uri.getRawAuthority(), IDN.ALLOW_UNASSIGNED) + path + query
            );
        }
        return uri;
    }

    private static String encodeIllegalCharacters(final String text) {
        final StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            final boolean strayPercent = c == '%'
                && !(i + 2 < text.length() && isHex(text.charAt(i + 1)) && isHex(text.charAt(i + 2)));
            if (strayPercent || c <= 0x20 || c == 0x7f || "\"<>\\^`{|}".indexOf(c) >= 0) {
                out.append('%').append(String.format("%02X", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean isHex(final char c) {
        return Character.digit(c, 16) >= 0;
    }
}
