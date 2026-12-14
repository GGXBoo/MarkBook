package com.ggx.markbook.editor.wysiwyg;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 不可变的 Markdown 文档：持有原始文本、行、块以及两者之间的偏移换算。
 *
 * <p>所有编辑操作都返回新的 {@link MarkdownDocument}，不修改自身。
 * 文本永远是用户原始输入，块只是它的视图，因此保存/导出无损。</p>
 */
public final class MarkdownDocument {

    private static final MarkdownDocument EMPTY = new MarkdownDocument("");

    private final String text;
    private final List<String> lines;
    private final List<MarkdownBlock> blocks;
    private final int[] lineStarts;

    private MarkdownDocument(String text) {
        this.text = text;
        this.lines = Collections.unmodifiableList(MarkdownBlocks.splitLines(text));
        this.blocks = Collections.unmodifiableList(MarkdownBlocks.parse(lines));
        this.lineStarts = new int[lines.size()];
        int offset = 0;
        for (int i = 0; i < lines.size(); i++) {
            lineStarts[i] = offset;
            offset += lines.get(i).length() + 1;
        }
    }

    public static MarkdownDocument empty() {
        return EMPTY;
    }

    public static MarkdownDocument of(String text) {
        if (text == null || text.isEmpty()) {
            return EMPTY;
        }
        return new MarkdownDocument(text);
    }

    public String text() {
        return text;
    }

    public List<String> lines() {
        return lines;
    }

    public List<MarkdownBlock> blocks() {
        return blocks;
    }

    public int lineCount() {
        return lines.size();
    }

    public String line(int line) {
        return lines.get(line);
    }

    /** 指定行第一个字符的偏移。 */
    public int lineStart(int line) {
        return lineStarts[Math.max(0, Math.min(line, lines.size() - 1))];
    }

    /** 指定行末的偏移（不含换行符）。 */
    public int lineEnd(int line) {
        int index = Math.max(0, Math.min(line, lines.size() - 1));
        return lineStarts[index] + lines.get(index).length();
    }

    /** 块起始偏移。 */
    public int blockStart(MarkdownBlock block) {
        return lineStart(block.startLine());
    }

    /** 块结束偏移（不含）。 */
    public int blockEnd(MarkdownBlock block) {
        return lineEnd(block.endLine());
    }

    /** 块的原始源码（多行以 \n 连接）。 */
    public String blockSource(MarkdownBlock block) {
        StringBuilder sb = new StringBuilder();
        for (int line = block.startLine(); line <= block.endLine(); line++) {
            if (line > block.startLine()) {
                sb.append('\n');
            }
            sb.append(lines.get(line));
        }
        return sb.toString();
    }

    public MarkdownBlock blockAt(int index) {
        return blocks.get(index);
    }

    public int blockIndex(MarkdownBlock block) {
        return blocks.indexOf(block);
    }

    /** 包含指定偏移的块下标；偏移越界时收敛到首/末块。 */
    public int blockIndexAtOffset(int offset) {
        int line = offsetToLine(offset);
        for (int i = 0; i < blocks.size(); i++) {
            MarkdownBlock block = blocks.get(i);
            if (line >= block.startLine() && line <= block.endLine()) {
                return i;
            }
        }
        return blocks.size() - 1;
    }

    public MarkdownBlock blockAtOffset(int offset) {
        return blocks.get(blockIndexAtOffset(offset));
    }

    public int offsetToLine(int offset) {
        int clamped = Math.max(0, Math.min(offset, text.length()));
        int low = 0;
        int high = lineStarts.length - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (lineStarts[mid] <= clamped) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    public MarkdownDocument replaceRange(int start, int end, String replacement) {
        int from = Math.max(0, Math.min(start, text.length()));
        int to = Math.max(from, Math.min(end, text.length()));
        String value = replacement == null ? "" : replacement;
        return of(text.substring(0, from) + value + text.substring(to));
    }

    public MarkdownDocument replaceBlock(MarkdownBlock block, String newSource) {
        return replaceRange(blockStart(block), blockEnd(block), newSource);
    }

    public MarkdownDocument insert(int offset, String value) {
        return replaceRange(offset, offset, value);
    }

    /**
     * 大小写不敏感的全量查找，返回互不重叠的 [start, end) 区间。
     */
    public List<int[]> find(String needle) {
        List<int[]> result = new ArrayList<>();
        if (needle == null || needle.isEmpty()) {
            return result;
        }
        String haystack = text.toLowerCase();
        String lower = needle.toLowerCase();
        int from = 0;
        while (true) {
            int index = haystack.indexOf(lower, from);
            if (index < 0) {
                break;
            }
            result.add(new int[]{index, index + needle.length()});
            from = index + Math.max(needle.length(), 1);
        }
        return result;
    }
}
