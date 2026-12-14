package com.ggx.markbook.editor.wysiwyg;

import java.util.Collections;
import java.util.List;

/**
 * 一个 Markdown 块，对应源文档中一段连续的行区间 {@code [startLine, endLine]}（0 基、闭区间）。
 *
 * <p>设计要点：块只是<b>源码行区间的渲染视图</b>，任何渲染/编辑动作都不会改写文本本身。
 * 因此文档在内存里始终是原始 Markdown，保存、导出、往返都不会丢信息。</p>
 */
public final class MarkdownBlock {

    public enum Type {
        /** 空行（可能连续多行合并为一个块） */
        BLANK,
        /** ATX 标题：{@code # 标题} */
        HEADING,
        /** Setext 标题：文本 + {@code ===} / {@code ---} 下划线 */
        SETEXT_HEADING,
        /** 普通段落 */
        PARAGRAPH,
        /** 无序列表项 */
        BULLET_ITEM,
        /** 有序列表项 */
        ORDERED_ITEM,
        /** 任务列表项 */
        TASK_ITEM,
        /** 引用块 */
        QUOTE,
        /** 围栏代码块 */
        FENCED_CODE,
        /** 表格 */
        TABLE,
        /** 独占一行的图片 */
        IMAGE,
        /** 分割线 */
        THEMATIC_BREAK,
        /** 原始 HTML 块 */
        HTML,
        /** 独占的公式块：{@code $$ ... $$}，可跨多行 */
        MATH;

        public boolean isList() {
            return this == BULLET_ITEM || this == ORDERED_ITEM || this == TASK_ITEM;
        }

        public boolean isHeading() {
            return this == HEADING || this == SETEXT_HEADING;
        }
    }

    private final Type type;
    private final int startLine;
    private final int endLine;
    private final int headingLevel;
    private final String marker;
    private final boolean taskChecked;
    private final String fence;
    private final String info;
    private final List<String> tableAlignments;
    private final String imageSrc;
    private final String imageAlt;

    private MarkdownBlock(Type type, int startLine, int endLine, int headingLevel,
                           String marker, boolean taskChecked, String fence, String info,
                           List<String> tableAlignments, String imageSrc, String imageAlt) {
        this.type = type;
        this.startLine = startLine;
        this.endLine = endLine;
        this.headingLevel = headingLevel;
        this.marker = marker;
        this.taskChecked = taskChecked;
        this.fence = fence;
        this.info = info;
        this.tableAlignments = tableAlignments;
        this.imageSrc = imageSrc;
        this.imageAlt = imageAlt;
    }

    public static MarkdownBlock blank(int startLine, int endLine) {
        return new MarkdownBlock(Type.BLANK, startLine, endLine, 0, "", false, "", "",
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock heading(int startLine, int endLine, int level) {
        return new MarkdownBlock(Type.HEADING, startLine, endLine, level, "", false, "", "",
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock setextHeading(int startLine, int endLine, int level) {
        return new MarkdownBlock(Type.SETEXT_HEADING, startLine, endLine, level, "", false, "", "",
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock paragraph(int startLine, int endLine) {
        return new MarkdownBlock(Type.PARAGRAPH, startLine, endLine, 0, "", false, "", "",
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock listItem(Type type, int startLine, int endLine,
                                         String marker, boolean taskChecked) {
        if (!type.isList()) {
            throw new IllegalArgumentException("not a list type: " + type);
        }
        return new MarkdownBlock(type, startLine, endLine, 0, marker, taskChecked, "", "",
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock quote(int startLine, int endLine) {
        return new MarkdownBlock(Type.QUOTE, startLine, endLine, 0, ">", false, "", "",
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock fencedCode(int startLine, int endLine, String fence, String info) {
        return new MarkdownBlock(Type.FENCED_CODE, startLine, endLine, 0, "", false, fence, info,
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock table(int startLine, int endLine, List<String> alignments) {
        return new MarkdownBlock(Type.TABLE, startLine, endLine, 0, "", false, "", "",
                alignments, "", "");
    }

    public static MarkdownBlock image(int startLine, int endLine, String src, String alt) {
        return new MarkdownBlock(Type.IMAGE, startLine, endLine, 0, "", false, "", "",
                Collections.emptyList(), src, alt);
    }

    public static MarkdownBlock thematicBreak(int startLine) {
        return new MarkdownBlock(Type.THEMATIC_BREAK, startLine, startLine, 0, "", false, "", "",
                Collections.emptyList(), "", "");
    }

    public static MarkdownBlock html(int startLine, int endLine) {
        return new MarkdownBlock(Type.HTML, startLine, endLine, 0, "", false, "", "",
                Collections.emptyList(), "", "");
    }

    /**
     * 公式块。{@code fence} 记录定界符（目前为 {@code $$}），
     * 供渲染时判断首尾是否需要剔除。
     */
    public static MarkdownBlock math(int startLine, int endLine, String fence) {
        return new MarkdownBlock(Type.MATH, startLine, endLine, 0, "", false, fence, "",
                Collections.emptyList(), "", "");
    }

    public Type type() {
        return type;
    }

    public int startLine() {
        return startLine;
    }

    public int endLine() {
        return endLine;
    }

    /** 块占用的行数（至少 1）。 */
    public int lineCount() {
        return endLine - startLine + 1;
    }

    /** 标题级别 1-6，非标题返回 0。 */
    public int headingLevel() {
        return headingLevel;
    }

    /** 列表符号原样文本（如 {@code "-"}、{@code "1."}、{@code ">"}）。 */
    public String marker() {
        return marker;
    }

    public boolean taskChecked() {
        return taskChecked;
    }

    /** 围栏代码块的围栏字符串（``` 或 ~~~）。 */
    public String fence() {
        return fence;
    }

    /** 围栏代码块的语言标识，没有则为空串。 */
    public String info() {
        return info;
    }

    /** 表格各列对齐方式：left / center / right / none。 */
    public List<String> tableAlignments() {
        return tableAlignments;
    }

    public String imageSrc() {
        return imageSrc;
    }

    public String imageAlt() {
        return imageAlt;
    }

    @Override
    public String toString() {
        return type + "[" + startLine + ".." + endLine + "]";
    }
}
