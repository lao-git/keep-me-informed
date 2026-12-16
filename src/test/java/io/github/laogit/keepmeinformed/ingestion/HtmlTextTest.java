package io.github.laogit.keepmeinformed.ingestion;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class HtmlTextTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t\n", "<p> </p>", "<b></b>", "<!-- only a comment -->",
            "<script>alert(1)</script>", "&nbsp;", "&nbsp;&nbsp;"})
    void returnsNullWhenNothingReadableRemains(String raw) {
        assertThat(HtmlText.toPlainText(raw)).isNull();
    }

    @Test
    void keepsPlainTextUnchanged() {
        assertThat(HtmlText.toPlainText("Plain title 1.0")).isEqualTo("Plain title 1.0");
        assertThat(HtmlText.toPlainText("AT&T reports earnings")).isEqualTo("AT&T reports earnings");
    }

    @Test
    void stripsInlineAndBlockTags() {
        assertThat(HtmlText.toPlainText("<p>Hello <b>world</b> and <em>friends</em></p>"))
                .isEqualTo("Hello world and friends");
        assertThat(HtmlText.toPlainText("<div>One</div><div>Two</div>")).isEqualTo("One Two");
        assertThat(HtmlText.toPlainText("Line one<br>Line two<br/>Line three"))
                .isEqualTo("Line one Line two Line three");
        assertThat(HtmlText.toPlainText("<ul><li>First</li><li>Second</li></ul>")).isEqualTo("First Second");
        assertThat(HtmlText.toPlainText("<p>Pic <img src=\"x.png\" alt=\"ignored\"> here</p>")).isEqualTo("Pic here");
    }

    @Test
    void ignoresAngleBracketsInsideQuotedAttributes() {
        assertThat(HtmlText.toPlainText("<a href=\"https://example.com/?a=1&b=2\" title=\"x > y\">Read more</a>"))
                .isEqualTo("Read more");
    }

    @Test
    void decodesNamedAndNumericEntitiesOnce() {
        assertThat(HtmlText.toPlainText("AT&amp;T &lt;3 &#8212; &quot;quoted&quot; &apos;single&apos;"))
                .isEqualTo("AT&T <3 \u2014 \"quoted\" 'single'");
        assertThat(HtmlText.toPlainText("Fish&nbsp;&amp; chips")).isEqualTo("Fish & chips");
        assertThat(HtmlText.toPlainText("&#x1F600; &#169; &euro;")).isEqualTo("\uD83D\uDE00 \u00A9 \u20AC");
    }

    @Test
    void neverDecodesEntitiesRecursively() {
        assertThat(HtmlText.toPlainText("&amp;lt;b&amp;gt;bold&amp;lt;/b&amp;gt;"))
                .isEqualTo("&lt;b&gt;bold&lt;/b&gt;");
        assertThat(HtmlText.toPlainText("&lt;script&gt;alert(1)&lt;/script&gt;"))
                .isEqualTo("<script>alert(1)</script>");
    }

    @Test
    void leavesUnknownAndMalformedEntitiesAlone() {
        assertThat(HtmlText.toPlainText("A &unknown; B &#xZZ; &#; &amp")).isEqualTo("A &unknown; B &#xZZ; &#; &amp");
    }

    @Test
    void removesScriptStyleAndComments() {
        assertThat(HtmlText.toPlainText("<p>Keep<script>alert('x')</script> this<style>.a{color:red}</style> text</p>"))
                .isEqualTo("Keep this text");
        assertThat(HtmlText.toPlainText("Before<!-- hidden <b>stuff</b> -->After")).isEqualTo("BeforeAfter");
        assertThat(HtmlText.toPlainText("<p>Keep<script src=\"x.js\"/> this</p>")).isEqualTo("Keep this");
        assertThat(HtmlText.toPlainText("<p>Keep<script>alert('x')")).isEqualTo("Keep");
    }

    @Test
    void keepsAngleBracketsThatAreNotMarkup() {
        assertThat(HtmlText.toPlainText("5 < 10 and 10 > 5")).isEqualTo("5 < 10 and 10 > 5");
        assertThat(HtmlText.toPlainText("<3 love")).isEqualTo("<3 love");
        assertThat(HtmlText.toPlainText("a <b")).isEqualTo("a <b");
    }

    @Test
    void handlesUnclosedAndStrayTags() {
        assertThat(HtmlText.toPlainText("<p>Hello")).isEqualTo("Hello");
        assertThat(HtmlText.toPlainText("Hello <b>world")).isEqualTo("Hello world");
        assertThat(HtmlText.toPlainText("Hello </p>")).isEqualTo("Hello");
    }

    @Test
    void removesDoctypeProcessingInstructionsAndCdataWrappers() {
        assertThat(HtmlText.toPlainText("<!DOCTYPE html><?xml version=\"1.0\"?><p>Hi</p>")).isEqualTo("Hi");
        assertThat(HtmlText.toPlainText("<![CDATA[<p>Inside</p>]]>")).isEqualTo("Inside");
    }

    @Test
    void collapsesWhitespaceAndDropsControlCharacters() {
        assertThat(HtmlText.toPlainText("  a \n\t  b  ")).isEqualTo("a b");
        assertThat(HtmlText.toPlainText("a\u00A0\u00A0b")).isEqualTo("a b");
        assertThat(HtmlText.toPlainText("a\u0001b")).isEqualTo("a b");
        assertThat(HtmlText.toPlainText("a\u200Bb")).isEqualTo("a b");
    }

    @Test
    void preservesEmojiSurrogatePairs() {
        assertThat(HtmlText.toPlainText("Hi \uD83D\uDE00 there")).isEqualTo("Hi \uD83D\uDE00 there");
        assertThat(HtmlText.toPlainText("&#x1F680; launch")).isEqualTo("\uD83D\uDE80 launch");
    }
}
