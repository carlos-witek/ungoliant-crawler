package org.carlos.ungoliant.digester.services.pages;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinkExtractorTest {

    private final LinkExtractor extractor = new LinkExtractor();

    private List<URI> extract(final String html) {
        return extractor.extract(html.getBytes(StandardCharsets.UTF_8), "https://example.com/dir/page.html");
    }

    @Test
    void resolvesRelativeLinksAgainstThePageUrl() {
        assertThat(extract("""
                <a href="https://other.org/x">abs</a>
                <a href="/root">root</a>
                <a href="sibling.html">sibling</a>
                <a href="../up">up</a>
                <a href="//cdn.example.net/lib">protocol-relative</a>"""))
            .containsExactly(
                URI.create("https://other.org/x"),
                URI.create("https://example.com/root"),
                URI.create("https://example.com/dir/sibling.html"),
                URI.create("https://example.com/up"),
                URI.create("https://cdn.example.net/lib")
            );
    }

    @Test
    void honoursBaseHref() {
        assertThat(extract("<head><base href='https://base.example/sub/'></head><a href='x'>x</a>"))
            .containsExactly(URI.create("https://base.example/sub/x"));
    }

    @Test
    void dropsFragmentsAndDuplicatesKeepingDocumentOrder() {
        assertThat(extract("""
                <a href="/b">b</a><a href="/a#top">a</a><a href="/b#again">b again</a><a href="#local">local</a>"""))
            .containsExactly(
                URI.create("https://example.com/b"),
                URI.create("https://example.com/a"),
                URI.create("https://example.com/dir/page.html")
            );
    }

    @Test
    void ignoresNonHttpLinksAndAnchorsWithoutHref() {
        assertThat(extract("""
                <a href="mailto:me@example.com">mail</a>
                <a href="javascript:void(0)">js</a>
                <a href="tel:+441234">tel</a>
                <a name="anchor">no href</a>
                <link href="/style.css" rel="stylesheet">
                <img src="/pic.png">""")).isEmpty();
    }

    @Test
    void copesWithBrokenMarkup() {
        assertThat(extract("<div><a href='/one'>one<p><a href=/two>two</div></span>"))
            .containsExactly(URI.create("https://example.com/one"), URI.create("https://example.com/two"));
    }

    @Test
    void returnsNothingForAPageWithoutLinks() {
        assertThat(extract("<html><body><p>No links here</p></body></html>")).isEmpty();
        assertThat(extract("")).isEmpty();
    }

    @Test
    void detectsCharsetFromMetaTag() {
        final byte[] latin1 = "<meta charset='ISO-8859-1'><a href='/café'>café</a>"
            .getBytes(StandardCharsets.ISO_8859_1);

        assertThat(extractor.extract(latin1, "https://example.com/"))
            .containsExactly(URI.create("https://example.com/caf%C3%A9"));
    }

    @Test
    void keepsLinksWithCharactersThatJavaNetUriRejects() {
        assertThat(extract("""
                <a href="/my page.html">space</a>
                <a href="/w?a|b">pipe</a>
                <a href="/q?x={y}">braces</a>
                <a href="/100%.html">stray percent</a>
                <a href="/caf%C3%A9">already encoded</a>
                <a href="http://b\u00fccher.de/x">IDN host</a>"""))
            .containsExactly(
                URI.create("https://example.com/my%20page.html"),
                URI.create("https://example.com/w?a%7Cb"),
                URI.create("https://example.com/q?x=%7By%7D"),
                URI.create("https://example.com/100%25.html"),
                URI.create("https://example.com/caf%C3%A9"),
                URI.create("http://xn--bcher-kva.de/x")
            );
    }

    @Test
    void usesTheCharsetFromTheContentTypeHeader() {
        final byte[] latin1 = "<a href='/caf\u00e9'>caf\u00e9</a>".getBytes(StandardCharsets.ISO_8859_1);

        assertThat(extractor.extract(latin1, "https://example.com/", "text/html; charset=ISO-8859-1"))
            .containsExactly(URI.create("https://example.com/caf%C3%A9"));
    }

    @Test
    void ignoresAMissingOrUnknownCharset() {
        assertThat(LinkExtractor.charsetOf("text/html")).isNull();
        assertThat(LinkExtractor.charsetOf("text/html; charset=no-such-charset")).isNull();
        assertThat(LinkExtractor.charsetOf("text/html; Charset=\"UTF-8\"")).isEqualTo("UTF-8");
        assertThat(LinkExtractor.charsetOf(null)).isNull();
    }
}
