package org.carlos.ungoliant.digester.services.pages;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/**
 * Extracts the hyperlinks ({@code <a href>}) from a page. Relative links are
 * resolved against the page URL (or its {@code <base href>}), only http/https
 * links are kept, fragments are dropped, and duplicates are removed while
 * keeping document order.
 */
@Slf4j
@Component
public class LinkExtractor {

    private static final Pattern CHARSET = Pattern.compile("charset\\s*=\\s*\"?([^\";\\s]+)", Pattern.CASE_INSENSITIVE);

    public List<URI> extract(final byte[] html, final String pageUrl) {
        return extract(html, pageUrl, null);
    }

    /**
     * @param contentType the HTTP Content-Type the page was served with (may be
     *                    null). Its {@code charset}, when present and supported, is
     *                    used to decode the page, as the HTML spec requires;
     *                    otherwise jsoup detects the charset from the BOM or
     *                    {@code <meta charset>}, defaulting to UTF-8.
     */
    public List<URI> extract(final byte[] html, final String pageUrl, final String contentType) {
        final Document document;
        try {
            document = Jsoup.parse(new ByteArrayInputStream(html), charsetOf(contentType), pageUrl);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        final Set<URI> links = new LinkedHashSet<>();
        for (final Element anchor : document.select("a[href]")) {
            normalize(anchor.absUrl("href")).ifPresent(links::add);
        }
        return List.copyOf(links);
    }

    /**
     * The charset named in a Content-Type header value, or null if there is none or
     * it is not supported.
     */
    static String charsetOf(final String contentType) {
        if (contentType == null) {
            return null;
        }
        final Matcher match = CHARSET.matcher(contentType);
        if (!match.find()) {
            return null;
        }
        final String name = match.group(1);
        try {
            return Charset.isSupported(name) ? name : null;
        } catch (final IllegalCharsetNameException e) {
            return null;
        }
    }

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
