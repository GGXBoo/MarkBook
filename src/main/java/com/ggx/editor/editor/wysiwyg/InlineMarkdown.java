package com.ggx.editor.editor.wysiwyg;

import com.vladsch.flexmark.ast.AutoLink;
import com.vladsch.flexmark.ast.Code;
import com.vladsch.flexmark.ast.HardLineBreak;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.InlineLinkNode;
import com.vladsch.flexmark.ast.MailLink;
import com.vladsch.flexmark.ast.SoftLineBreak;
import com.vladsch.flexmark.ast.Text;
import com.vladsch.flexmark.ext.gfm.strikethrough.StrikethroughExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.DelimitedNode;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.sequence.BasedSequence;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 行内 Markdown 扫描器：把一段行内文本切分成连续的、不重叠的 {@link Span}。
 *
 * <p>基于 flexmark 的行内解析结果生成，因此强调嵌套、转义、代码跨度等
 * 边界情况与 CommonMark 保持一致，不需要自己维护正则规则。</p>
 *
 * <p>跨度覆盖整个输入（第一段 {@code start()==0}、最后一段 {@code end()==text.length()}）。
 * 渲染端据此决定"隐藏哪些字符"（{@code marker}）与"套什么样式"（{@code styles()}）：</p>
 * <ul>
 *   <li>非编辑态：只画 {@code !marker} 的片段，得到排版后的效果；</li>
 *   <li>编辑态：画全部片段，但 {@code marker} 片段淡化显示，保留可编辑性。</li>
 * </ul>
 */
public final class InlineMarkdown {

    public enum Style {
        TEXT, STRONG, EM, CODE, DEL, LINK, IMAGE, ESCAPED
    }

    /** 一段带样式的连续字符。 */
    public static final class Span {
        private final int start;
        private final int end;
        private final Set<Style> styles;
        private final boolean marker;

        Span(int start, int end, Set<Style> styles, boolean marker) {
            this.start = start;
            this.end = end;
            this.styles = styles.isEmpty()
                    ? EnumSet.noneOf(Style.class)
                    : EnumSet.copyOf(styles);
            this.marker = marker;
        }

        public int start() {
            return start;
        }

        public int end() {
            return end;
        }

        public boolean marker() {
            return marker;
        }

        /** 主要样式，用于简单判断；完整信息见 {@link #styles()}。 */
        public Style style() {
            for (Style candidate : new Style[]{Style.STRONG, Style.EM, Style.CODE, Style.DEL,
                    Style.LINK, Style.IMAGE, Style.ESCAPED}) {
                if (styles.contains(candidate)) {
                    return candidate;
                }
            }
            return Style.TEXT;
        }

        public Set<Style> styles() {
            return styles;
        }

        public String text(String source) {
            return source.substring(start, end);
        }

        @Override
        public String toString() {
            return start + "-" + end + " " + styles + (marker ? " marker" : "");
        }
    }

    private static final Object LOCK = new Object();
    private static final Parser PARSER;

    static {
        MutableDataSet options = new MutableDataSet();
        options.set(Parser.EXTENSIONS, List.of(StrikethroughExtension.create()));
        PARSER = Parser.builder(options).build();
    }

    private InlineMarkdown() {
    }

    public static List<Span> parse(String text) {
        List<Span> spans = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return spans;
        }
        Node root;
        synchronized (LOCK) {
            root = PARSER.parse(text);
        }
        collect(root, EnumSet.noneOf(Style.class), spans);
        return normalize(spans, text.length());
    }

    /** 渲染后的可见文本（去掉所有标记字符）。 */
    public static String visibleText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Span span : parse(text)) {
            if (!span.marker()) {
                sb.append(span.text(text));
            }
        }
        return sb.toString();
    }

    private static void collect(Node node, Set<Style> inherited, List<Span> out) {
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            visit(child, inherited, out);
        }
    }

    private static void visit(Node node, Set<Style> inherited, List<Span> out) {
        if (node instanceof Image image) {
            emitImage(image, inherited, out);
            return;
        }
        if (node instanceof InlineLinkNode link) {
            emitLink(link, inherited, out);
            return;
        }
        if (node instanceof AutoLink || node instanceof MailLink) {
            emitAutoLink(node, inherited, out);
            return;
        }
        if (node instanceof Code code) {
            emitCode(code, inherited, out);
            return;
        }
        if (node instanceof DelimitedNode) {
            emitDelimited(node, inherited, out);
            return;
        }
        if (node instanceof Text text) {
            emitText(text, inherited, out);
            return;
        }
        if (node instanceof SoftLineBreak || node instanceof HardLineBreak) {
            out.add(new Span(node.getStartOffset(), node.getEndOffset(), inherited, false));
            return;
        }
        if (node.getFirstChild() != null) {
            collect(node, inherited, out);
            return;
        }
        if (node.getEndOffset() > node.getStartOffset()) {
            out.add(new Span(node.getStartOffset(), node.getEndOffset(), inherited, false));
        }
    }

    private static void emitDelimited(Node node, Set<Style> inherited, List<Span> out) {
        DelimitedNode delimited = (DelimitedNode) node;
        Set<Style> inner = with(inherited, styleOf(delimited));
        emitMarker(delimited.getOpeningMarker(), out);
        collect(node, inner, out);
        emitMarker(delimited.getClosingMarker(), out);
    }

    private static Style styleOf(DelimitedNode node) {
        String name = node.getClass().getSimpleName();
        return switch (name) {
            case "StrongEmphasis" -> Style.STRONG;
            case "Emphasis" -> Style.EM;
            case "Strikethrough" -> Style.DEL;
            case "Code" -> Style.CODE;
            default -> Style.TEXT;
        };
    }

    private static void emitCode(Code code, Set<Style> inherited, List<Span> out) {
        Set<Style> inner = with(inherited, Style.CODE);
        emitMarker(code.getOpeningMarker(), out);
        if (code.getEndOffset() > code.getStartOffset()) {
            // 代码跨度内部不再解析，整段按代码样式输出
            int start = code.getOpeningMarker().getEndOffset();
            int end = code.getClosingMarker().getStartOffset();
            if (end > start) {
                out.add(new Span(start, end, inner, false));
            }
        }
        emitMarker(code.getClosingMarker(), out);
    }

    private static void emitLink(InlineLinkNode link, Set<Style> inherited, List<Span> out) {
        Set<Style> inner = with(inherited, Style.LINK);
        emitMarker(link.getTextOpeningMarker(), out);
        collect(link, inner, out);
        emitMarker(link.getTextClosingMarker(), out);
        int from = link.getLinkOpeningMarker().getStartOffset();
        int to = link.getLinkClosingMarker().getEndOffset();
        if (to > from) {
            out.add(new Span(from, to, inherited, true));
        }
    }

    private static void emitImage(Image image, Set<Style> inherited, List<Span> out) {
        Set<Style> inner = with(inherited, Style.IMAGE);
        emitMarker(image.getTextOpeningMarker(), out);
        collect(image, inner, out);
        emitMarker(image.getTextClosingMarker(), out);
        int from = image.getLinkOpeningMarker().getStartOffset();
        int to = image.getLinkClosingMarker().getEndOffset();
        if (to > from) {
            out.add(new Span(from, to, inherited, true));
        }
    }

    private static void emitAutoLink(Node node, Set<Style> inherited, List<Span> out) {
        Set<Style> inner = with(inherited, Style.LINK);
        int start = node.getStartOffset();
        int end = node.getEndOffset();
        if (end - start >= 2) {
            out.add(new Span(start, start + 1, inherited, true));
            out.add(new Span(start + 1, end - 1, inner, false));
            out.add(new Span(end - 1, end, inherited, true));
        } else if (end > start) {
            out.add(new Span(start, end, inner, false));
        }
    }

    /** Text 节点里可能含反斜杠转义，把反斜杠标为标记、被转义字符标为 ESCAPED。 */
    private static void emitText(Text text, Set<Style> inherited, List<Span> out) {
        String raw = text.getChars().toString();
        int base = text.getStartOffset();
        int i = 0;
        int runStart = 0;
        while (i < raw.length()) {
            if (raw.charAt(i) == '\\' && i + 1 < raw.length()) {
                if (i > runStart) {
                    out.add(new Span(base + runStart, base + i, inherited, false));
                }
                out.add(new Span(base + i, base + i + 1, inherited, true));
                out.add(new Span(base + i + 1, base + i + 2,
                        with(inherited, Style.ESCAPED), false));
                i += 2;
                runStart = i;
            } else {
                i++;
            }
        }
        if (runStart < raw.length()) {
            out.add(new Span(base + runStart, base + raw.length(), inherited, false));
        }
    }

    private static void emitMarker(BasedSequence marker, List<Span> out) {
        if (marker == null || marker.isNull() || marker.getEndOffset() <= marker.getStartOffset()) {
            return;
        }
        out.add(new Span(marker.getStartOffset(), marker.getEndOffset(),
                EnumSet.noneOf(Style.class), true));
    }

    private static Set<Style> with(Set<Style> styles, Style addition) {
        if (addition == Style.TEXT || styles.contains(addition)) {
            return styles;
        }
        EnumSet<Style> copy = EnumSet.copyOf(styles);
        copy.add(addition);
        return copy;
    }

    /** 合并相邻同属性片段并补齐空隙，保证跨度连续覆盖 [0, length)。 */
    private static List<Span> normalize(List<Span> raw, int length) {
        List<Span> spans = new ArrayList<>();
        int cursor = 0;
        for (Span span : raw) {
            if (span.start() < 0 || span.end() > length || span.end() <= span.start()) {
                continue;
            }
            if (span.start() > cursor) {
                append(spans, new Span(cursor, span.start(),
                        EnumSet.noneOf(Style.class), false));
            }
            if (span.start() < cursor) {
                // 重叠片段：截断到 cursor 之后，避免跨度互相覆盖
                if (span.end() <= cursor) {
                    continue;
                }
                span = new Span(cursor, span.end(), span.styles(), span.marker());
            }
            append(spans, span);
            cursor = span.end();
        }
        if (cursor < length) {
            append(spans, new Span(cursor, length, EnumSet.noneOf(Style.class), false));
        }
        return spans;
    }

    private static void append(List<Span> spans, Span span) {
        if (!spans.isEmpty()) {
            Span last = spans.get(spans.size() - 1);
            if (last.end() == span.start() && last.styles().equals(span.styles())
                    && last.marker() == span.marker()) {
                spans.set(spans.size() - 1,
                        new Span(last.start(), span.end(), span.styles(), span.marker()));
                return;
            }
        }
        spans.add(span);
    }
}
