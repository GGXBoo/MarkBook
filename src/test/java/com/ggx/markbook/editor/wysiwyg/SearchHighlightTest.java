package com.ggx.markbook.editor.wysiwyg;

import com.ggx.markbook.utils.Range;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 搜索命中的字符级切分。
 *
 * <p>回归背景：早先整段文本只套一个样式类，命中会把整行染色；
 * 而且样式只改文字颜色、没有底色，看起来就是“搜索没有高亮”。</p>
 */
class SearchHighlightTest {

    private static String render(List<int[]> runs) {
        StringBuilder sb = new StringBuilder();
        for (int[] run : runs) {
            sb.append("[").append(run[0]).append(",").append(run[1]).append(run[2] == 1 ? "H" : "-").append("]");
        }
        return sb.toString();
    }

    @Test
    void noHitsIsSingleRun() {
        assertEquals("[0,5-]", render(BlockRenderer.splitByHits("hello", 0, List.of())));
    }

    @Test
    void hitInMiddleSplitsIntoThree() {
        // "第一段包含关键词 hello 在这里"：hello 位于 [9,14)
        String text = "第一段包含关键词 hello 在这里";
        List<int[]> runs = BlockRenderer.splitByHits(text, 0, List.of(new Range(9, 14)));
        assertEquals("[0,9-][9,14H][14,18-]", render(runs));
        assertEquals("hello", text.substring(runs.get(1)[0], runs.get(1)[1]));
    }

    @Test
    void hitAtStartAndEnd() {
        assertEquals("[0,2H][2,5-]", render(BlockRenderer.splitByHits("hello", 0, List.of(new Range(0, 2)))));
        assertEquals("[0,3-][3,5H]", render(BlockRenderer.splitByHits("hello", 0, List.of(new Range(3, 5)))));
    }

    @Test
    void wholeTextHit() {
        assertEquals("[0,5H]", render(BlockRenderer.splitByHits("hello", 0, List.of(new Range(0, 5)))));
    }

    @Test
    void multipleHitsInOneSegment() {
        // "a b a b" 长 7：命中首尾两个 a，尾部 " b" 必须保留
        List<int[]> runs = BlockRenderer.splitByHits("a b a b", 0,
                List.of(new Range(0, 1), new Range(4, 5)));
        assertEquals("[0,1H][1,4-][4,5H][5,7-]", render(runs));
    }

    @Test
    void globalOffsetShiftsHitWindow() {
        // 文本是文档中 [10,15) 的一段，命中在 [12,14)
        List<int[]> runs = BlockRenderer.splitByHits("hello", 10, List.of(new Range(12, 14)));
        assertEquals("[0,2-][2,4H][4,5-]", render(runs));
    }

    @Test
    void hitSpanningOutsideIsClipped() {
        // 命中 [0,100) 超出本段，只染本段
        List<int[]> runs = BlockRenderer.splitByHits("hello", 10, List.of(new Range(0, 100)));
        assertEquals("[0,5H]", render(runs));
    }

    @Test
    void zeroLengthTextYieldsNothing() {
        assertTrue(BlockRenderer.splitByHits("", 0, List.of(new Range(0, 3))).isEmpty());
    }

    @Test
    void runsTileExactlyWithoutGaps() {
        String text = "abcHELLOdefHELLOghi";
        List<int[]> runs = BlockRenderer.splitByHits(text, 0,
                List.of(new Range(3, 8), new Range(11, 16)));
        int expected = 0;
        int hitChars = 0;
        for (int[] run : runs) {
            assertEquals(expected, run[0], "contiguous");
            assertTrue(run[1] > run[0]);
            if (run[2] == 1) {
                assertEquals("HELLO", text.substring(run[0], run[1]));
                hitChars += run[1] - run[0];
            }
            expected = run[1];
        }
        assertEquals(text.length(), expected, "covers whole text");
        assertEquals(10, hitChars, "only matched chars are highlighted");
    }
}
