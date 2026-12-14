package com.ggx.markbook.editor.wysiwyg;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 表格单元格的行内偏移换算。
 *
 * <p>回归背景：单元格早先固定传 {@code globalOffset=0}，导致表格里的搜索命中
 * 标到完全不相干的位置（实测命中文字显示成 "o"、"元"）。</p>
 */
class TableHighlightTest {

    private static String texts(String line) {
        StringBuilder sb = new StringBuilder();
        for (String[] cell : BlockRenderer.splitRowCells(line)) {
            if (sb.length() > 0) sb.append("|");
            sb.append(cell[0]);
        }
        return sb.toString();
    }

    private static String offsets(String line) {
        StringBuilder sb = new StringBuilder();
        for (String[] cell : BlockRenderer.splitRowCells(line)) {
            if (sb.length() > 0) sb.append(",");
            sb.append(cell[1]);
        }
        return sb.toString();
    }

    @Test
    void leadingPipeIsSkipped() {
        assertEquals("a|b", texts("| a | b |"));
    }

    @Test
    void cellOffsetsPointAtTrimmedText() {
        // "| a | b |" 中 a 在 2，b 在 6
        assertEquals("2,6", offsets("| a | b |"));
    }

    @Test
    void tableWithNoOuterPipes() {
        assertEquals("a|b", texts("a | b"));
        // "a | b" 中 a 在 0，b 在 4
        assertEquals("0,4", offsets("a | b"));
    }

    @Test
    void escapedPipeStaysInCell() {
        assertEquals("a|b|c", texts("| a\\|b | c |"));
    }

    @Test
    void chineseCellOffsetsAreCharacterBased() {
        String line = "| 表头 hello | 第二列 |";
        assertEquals("表头 hello|第二列", texts(line));
        // "| 表头 hello | 第二列 |"：表头起于 2，"第二列" 起于 13
        assertEquals("2,13", offsets(line));
    }

    @Test
    void hitInsideCellMapsToCorrectGlobalOffset() {
        String line = "| 表头 hello | 第二列 |";
        List<String[]> cells = BlockRenderer.splitRowCells(line);
        int helloInCell = cells.get(0)[0].indexOf("hello");
        int globalStart = Integer.parseInt(cells.get(0)[1]) + helloInCell;
        assertEquals("hello", line.substring(globalStart, globalStart + 5));
    }

    @Test
    void splitRowKeepsBackwardCompatibleText() {
        assertEquals(List.of("a", "b"), BlockRenderer.splitRow("| a | b |"));
    }
}
