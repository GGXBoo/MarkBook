package com.ggx.markbook.editor.wysiwyg;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownDocumentTest {

    @Test
    void emptyDocumentHasOneEmptyLine() {
        MarkdownDocument doc = MarkdownDocument.of("");
        assertEquals("", doc.text());
        assertEquals(1, doc.lineCount());
        assertEquals("", doc.line(0));
        assertEquals(1, doc.blocks().size());
    }

    @Test
    void lineOffsetsExcludeNewline() {
        MarkdownDocument doc = MarkdownDocument.of("ab\ncde\n");
        assertEquals(0, doc.lineStart(0));
        assertEquals(2, doc.lineEnd(0));
        assertEquals(3, doc.lineStart(1));
        assertEquals(6, doc.lineEnd(1));
        assertEquals(7, doc.lineStart(2));
        assertEquals(7, doc.lineEnd(2));
    }

    @Test
    void offsetToLineHandlesBoundaries() {
        MarkdownDocument doc = MarkdownDocument.of("ab\ncde\n");
        assertEquals(0, doc.offsetToLine(0));
        assertEquals(0, doc.offsetToLine(2));
        assertEquals(1, doc.offsetToLine(3));
        assertEquals(1, doc.offsetToLine(6));
        assertEquals(2, doc.offsetToLine(7));
    }

    @Test
    void blockSourceRoundTrips() {
        String doc = "# T\n\n- a\n- b\n\n```js\nx\n```";
        MarkdownDocument document = MarkdownDocument.of(doc);
        StringBuilder sb = new StringBuilder();
        List<MarkdownBlock> blocks = document.blocks();
        for (int i = 0; i < blocks.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(document.blockSource(blocks.get(i)));
        }
        assertEquals(doc, sb.toString());
    }

    @Test
    void replaceBlockReplacesExactlyItsLines() {
        MarkdownDocument doc = MarkdownDocument.of("# a\n\nhello\n\n# b");
        MarkdownBlock heading = doc.blocks().stream()
                .filter(b -> b.type() == MarkdownBlock.Type.HEADING && b.headingLevel() == 1)
                .findFirst().orElseThrow();
        MarkdownDocument changed = doc.replaceBlock(heading, "## a");
        assertEquals("## a\n\nhello\n\n# b", changed.text());
    }

    @Test
    void blockIndexAtOffsetFindsOwningBlock() {
        MarkdownDocument doc = MarkdownDocument.of("# a\n\nhello");
        assertEquals(0, doc.blockIndexAtOffset(0));
        assertEquals(2, doc.blockIndexAtOffset(doc.text().length() - 1));
    }

    @Test
    void findIsCaseInsensitiveAndNonOverlapping() {
        MarkdownDocument doc = MarkdownDocument.of("Foo foo FOO food");
        List<int[]> hits = doc.find("foo");
        assertEquals(4, hits.size());
        assertEquals(0, hits.get(0)[0]);
        assertEquals(3, hits.get(0)[1]);
        assertEquals(4, hits.get(1)[0]);
        assertEquals(8, hits.get(2)[0]);
        assertEquals(12, hits.get(3)[0]);
        assertEquals(15, hits.get(3)[1]);
    }

    @Test
    void findEmptyNeedleReturnsNothing() {
        assertTrue(MarkdownDocument.of("abc").find("").isEmpty());
    }
}
