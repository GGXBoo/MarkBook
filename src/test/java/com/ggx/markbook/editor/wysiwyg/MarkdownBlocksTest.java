package com.ggx.markbook.editor.wysiwyg;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownBlocksTest {

    /** 把块切回源文本，用于验证无损。 */
    private static String reconstruct(String text) {
        List<String> lines = MarkdownBlocks.splitLines(text);
        StringBuilder sb = new StringBuilder();
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(lines);
        for (int i = 0; i < blocks.size(); i++) {
            MarkdownBlock block = blocks.get(i);
            for (int line = block.startLine(); line <= block.endLine(); line++) {
                sb.append(lines.get(line));
                boolean lastLineOfDoc = line == lines.size() - 1;
                if (!lastLineOfDoc) {
                    sb.append('\n');
                }
            }
        }
        return sb.toString();
    }

    @Test
    void emptyDocumentIsSingleBlankBlock() {
        List<MarkdownBlock> blocks = MarkdownBlocks.parse("");
        assertEquals(1, blocks.size());
        assertEquals(MarkdownBlock.Type.BLANK, blocks.get(0).type());
        assertEquals("", reconstruct(""));
    }

    @Test
    void splitLinesKeepsTrailingEmptyLine() {
        assertEquals(List.of("a", "b", ""), MarkdownBlocks.splitLines("a\nb\n"));
        assertEquals(List.of("a", "b"), MarkdownBlocks.splitLines("a\nb"));
    }

    @Test
    void atxHeadingsCarryLevel() {
        String doc = "# One\n\n### Three\n###### Six";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(MarkdownBlock.Type.HEADING, blocks.get(0).type());
        assertEquals(1, blocks.get(0).headingLevel());
        assertEquals(3, blocks.get(2).headingLevel());
        assertEquals(6, blocks.get(3).headingLevel());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void fencedCodeSwallowsInnerLines() {
        String doc = "```java\n# not a heading\n- not a list\n```\nafter";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        MarkdownBlock code = blocks.get(0);
        assertEquals(MarkdownBlock.Type.FENCED_CODE, code.type());
        assertEquals("java", code.info());
        assertEquals(0, code.startLine());
        assertEquals(3, code.endLine());
        assertEquals(MarkdownBlock.Type.PARAGRAPH, blocks.get(1).type());
        assertEquals("after", MarkdownBlocks.splitLines(doc).get(blocks.get(1).startLine()));
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void unclosedFenceRunsToEndOfDocument() {
        String doc = "```\nstill code\nmore code";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(1, blocks.size());
        assertEquals(2, blocks.get(0).endLine());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void tildeFenceSupported() {
        String doc = "~~~python\nprint(1)\n~~~";
        MarkdownBlock block = MarkdownBlocks.parse(doc).get(0);
        assertEquals(MarkdownBlock.Type.FENCED_CODE, block.type());
        assertEquals("~~~", block.fence());
        assertEquals("python", block.info());
    }

    @Test
    void paragraphStopsAtBlockStart() {
        String doc = "para line one\npara line two\n# heading";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(MarkdownBlock.Type.PARAGRAPH, blocks.get(0).type());
        assertEquals(1, blocks.get(0).endLine());
        assertEquals(MarkdownBlock.Type.HEADING, blocks.get(1).type());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void listsDetectMarkerAndTask() {
        String doc = "- item\n- [x] done\n1. first\n+ star";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(MarkdownBlock.Type.BULLET_ITEM, blocks.get(0).type());
        assertEquals("-", blocks.get(0).marker());
        assertEquals(MarkdownBlock.Type.TASK_ITEM, blocks.get(1).type());
        assertTrue(blocks.get(1).taskChecked());
        assertEquals(MarkdownBlock.Type.ORDERED_ITEM, blocks.get(2).type());
        assertEquals("1.", blocks.get(2).marker());
        assertEquals(MarkdownBlock.Type.BULLET_ITEM, blocks.get(3).type());
        assertEquals("+", blocks.get(3).marker());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void nestedListItemsBecomeSeparateBlocks() {
        // 缩进的列表项必须独立成块，不能被当成上一项的续行拼成一行
        String doc = "- item\n  - nested\n  - nested two\n- next";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(4, blocks.size());
        assertEquals(MarkdownBlock.Type.BULLET_ITEM, blocks.get(0).type());
        assertEquals(0, blocks.get(0).startLine());
        assertEquals(0, blocks.get(0).endLine(), "parent item must not swallow nested line");
        assertEquals(1, blocks.get(1).startLine());
        assertEquals(2, blocks.get(2).startLine());
        assertEquals(3, blocks.get(3).startLine());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void nestedOrderedListInsideBullet() {
        String doc = "- parent\n  1. first\n  2. second";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(3, blocks.size());
        assertEquals(MarkdownBlock.Type.ORDERED_ITEM, blocks.get(1).type());
        assertEquals("1.", blocks.get(1).marker());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void listContinuationLinesJoinTheItem() {
        String doc = "- item\n  continued\nnext";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(MarkdownBlock.Type.BULLET_ITEM, blocks.get(0).type());
        assertEquals(1, blocks.get(0).endLine());
        assertEquals(MarkdownBlock.Type.PARAGRAPH, blocks.get(1).type());
    }

    @Test
    void quoteBlockGroupsConsecutiveLines() {
        String doc = "> a\n> b\n\n> c";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(MarkdownBlock.Type.QUOTE, blocks.get(0).type());
        assertEquals(1, blocks.get(0).endLine());
        assertEquals(MarkdownBlock.Type.QUOTE, blocks.get(2).type());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void thematicBreakVsSetextHeading() {
        assertEquals(MarkdownBlock.Type.THEMATIC_BREAK,
                MarkdownBlocks.parse("---").get(0).type());
        assertEquals(MarkdownBlock.Type.THEMATIC_BREAK,
                MarkdownBlocks.parse("***\n___").get(1 - 1).type());

        List<MarkdownBlock> setext = MarkdownBlocks.parse("Title\n===");
        assertEquals(MarkdownBlock.Type.SETEXT_HEADING, setext.get(0).type());
        assertEquals(1, setext.get(0).headingLevel());

        List<MarkdownBlock> setext2 = MarkdownBlocks.parse("Sub\n---");
        assertEquals(MarkdownBlock.Type.SETEXT_HEADING, setext2.get(0).type());
        assertEquals(2, setext2.get(0).headingLevel());
    }

    @Test
    void tableDetectedWithAlignments() {
        String doc = "| a | b |\n|:--|--:|\n| 1 | 2 |";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertEquals(1, blocks.size());
        MarkdownBlock table = blocks.get(0);
        assertEquals(MarkdownBlock.Type.TABLE, table.type());
        assertEquals(List.of("left", "right"), table.tableAlignments());
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void imageLineDetected() {
        MarkdownBlock block = MarkdownBlocks.parse("![alt text](./img/a.png)").get(0);
        assertEquals(MarkdownBlock.Type.IMAGE, block.type());
        assertEquals("./img/a.png", block.imageSrc());
        assertEquals("alt text", block.imageAlt());
    }

    @Test
    void consecutiveBlankLinesCollapseIntoOneBlock() {
        List<MarkdownBlock> blocks = MarkdownBlocks.parse("a\n\n\n\nb");
        assertEquals(MarkdownBlock.Type.BLANK, blocks.get(1).type());
        assertEquals(3, blocks.get(1).lineCount());
    }

    @Test
    void roundTripIsLosslessForMixedDocuments() {
        String doc = String.join("\n",
                "# Title",
                "",
                "Intro with **bold**, *em*, `code` and [link](https://example.com).",
                "",
                "- one",
                "- two",
                "  continued",
                "",
                "> quote",
                "",
                "```js",
                "console.log('hi');",
                "```",
                "",
                "| a | b |",
                "|---|---|",
                "| 1 | 2 |",
                "",
                "---",
                "",
                "![img](a.png)",
                "",
                "<div>raw</div>",
                "",
                "");
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(doc);
        assertNotNull(blocks);
        assertEquals(doc, reconstruct(doc));
    }

    @Test
    void blocksTileTheDocumentWithoutGapsOrOverlap() {
        String doc = "a\n\n# h\n- l\n```\nc\n```\n> q\n";
        List<String> lines = MarkdownBlocks.splitLines(doc);
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(lines);
        int expected = 0;
        for (MarkdownBlock block : blocks) {
            assertEquals(expected, block.startLine(), "block must start where previous ended");
            assertTrue(block.endLine() >= block.startLine());
            expected = block.endLine() + 1;
        }
        assertEquals(lines.size(), expected);
    }
}
