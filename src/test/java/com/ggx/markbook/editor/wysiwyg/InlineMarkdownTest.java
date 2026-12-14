package com.ggx.markbook.editor.wysiwyg;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InlineMarkdownTest {

    private static String visible(String text) {
        return InlineMarkdown.visibleText(text);
    }

    /** 跨度必须连续覆盖整段文本。 */
    private static void assertTiles(String text) {
        List<InlineMarkdown.Span> spans = InlineMarkdown.parse(text);
        int expected = 0;
        for (InlineMarkdown.Span span : spans) {
            assertEquals(expected, span.start(), "span must be contiguous in: " + text);
            assertTrue(span.end() > span.start());
            expected = span.end();
        }
        assertEquals(text.length(), expected, "spans must cover whole text: " + text);
    }

    @Test
    void plainTextIsOneRun() {
        assertEquals("hello world", visible("hello world"));
        assertTiles("hello world");
    }

    @Test
    void strongMarkersHidden() {
        assertEquals("bold", visible("**bold**"));
        assertTiles("**bold**");
        List<InlineMarkdown.Span> spans = InlineMarkdown.parse("**bold**");
        assertEquals(InlineMarkdown.Style.STRONG, spans.get(1).style());
        assertEquals("bold", spans.get(1).text("**bold**"));
    }

    @Test
    void emphasisMarkersHidden() {
        assertEquals("em", visible("*em*"));
        assertEquals("em", visible("_em_"));
    }

    @Test
    void codeSpanKeepsInnerAsterisks() {
        assertEquals("a*b", visible("`a*b`"));
        List<InlineMarkdown.Span> spans = InlineMarkdown.parse("`a*b`");
        assertEquals(InlineMarkdown.Style.CODE, spans.get(1).style());
    }

    @Test
    void strikethroughMarkersHidden() {
        assertEquals("gone", visible("~~gone~~"));
    }

    @Test
    void linkShowsLabelHidesUrl() {
        assertEquals("label", visible("[label](https://example.com/x)"));
        assertTiles("[label](https://example.com/x)");
    }

    @Test
    void imageShowsAltHidesPath() {
        assertEquals("alt", visible("![alt](./pic.png)"));
        assertTiles("![alt](./pic.png)");
    }

    @Test
    void escapedAsteriskStaysLiteral() {
        assertEquals("*not em*", visible("\\*not em\\*"));
        assertTiles("\\*not em\\*");
    }

    @Test
    void unmatchedMarkerStaysVisible() {
        assertEquals("2 * 3 = 6", visible("2 * 3 = 6"));
        assertEquals("*open", visible("*open"));
    }

    @Test
    void nestedStrongInsideEmphasis() {
        assertEquals("a bold em b", visible("*a **bold em** b*"));
        assertTiles("*a **bold em** b*");
        List<InlineMarkdown.Span> spans = InlineMarkdown.parse("*a **bold em** b*");
        boolean hasStrong = spans.stream()
                .anyMatch(s -> s.styles().contains(InlineMarkdown.Style.STRONG)
                        && s.text("*a **bold em** b*").equals("bold em"));
        assertTrue(hasStrong, "nested strong must be recognised");
    }

    @Test
    void autolinkShowsUrl() {
        assertEquals("https://x.dev", visible("<https://x.dev>"));
    }

    @Test
    void tilesForAwkwardInputs() {
        for (String s : List.of("", "a", "**", "`", "[]", "[a](b", "!!", "\\", "~~")) {
            assertTiles(s);
        }
    }
}
