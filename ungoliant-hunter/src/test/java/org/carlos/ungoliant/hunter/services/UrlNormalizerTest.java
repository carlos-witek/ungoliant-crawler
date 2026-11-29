package org.carlos.ungoliant.hunter.services;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class UrlNormalizerTest {

    @ParameterizedTest
    @CsvSource(
        { "https://example.com/a,           https://example.com/a", "HTTPS://Example.COM/Path,        https://example.com/Path", "https://example.com,             https://example.com/", "https://example.com/a#section,   https://example.com/a", "https://example.com/a?q=1#x,     https://example.com/a?q=1", "'  http://example.com:8080/  ',  http://example.com:8080/", "https://example.com/a%20b,       https://example.com/a%20b", "https://example.com/café,        https://example.com/caf%C3%A9", "https://example.com/my page,     https://example.com/my%20page", "https://example.com/w?a|b,       https://example.com/w?a%7Cb", "https://example.com/100%.html,   https://example.com/100%25.html", "http://bücher.de/x,              http://xn--bcher-kva.de/x", }
    )
    void normalizes(final String raw, final String expected) {
        assertThat(UrlNormalizer.normalize(raw)).contains(URI.create(expected));
    }

    @ParameterizedTest
    @ValueSource(
        strings = { "", "   ", "mailto:someone@example.com", "javascript:void(0)", "ftp://example.com/file", "/relative/path", "not a url", "http://" }
    )
    void rejects(final String raw) {
        assertThat(UrlNormalizer.normalize(raw)).isEmpty();
    }
}
