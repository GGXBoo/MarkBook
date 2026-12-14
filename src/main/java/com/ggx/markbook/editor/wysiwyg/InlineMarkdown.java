package com.ggx.markbook.editor.wysiwyg;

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
        TEXT, STRONG, EM, CODE, DEL, LINK, IMAGE, ESCAPED, MATH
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
        if (text == null || text.isEmpty()) {
            return new ArrayList<>();
        }
        List<int[]> mathRanges = findMathRanges(text);
        if (mathRanges.isEmpty()) {
            return normalize(parseWhole(text), text.length());
        }
        // 公式区域先“等长掩码”再交给 flexmark：
        // 1) 不掩码的话，flexmark 会把公式里的 _ ^ * 当成强调或转义，公式面目全非；
        // 2) 不能把公式直接切掉分段解析，否则 **a $x$ b** 这种跨公式的强调
        //    会在分段后配不上对，整个加粗就没了。
        // 掩码保持字符数不变，跨度偏移因此仍与原文本一一对应。
        List<Span> base = parseWhole(maskMath(text, mathRanges));
        return normalize(overlayMath(base, text.length(), mathRanges), text.length());
    }

    /** 把公式区域换成等长的中性字母，保留换行以免行数变化。 */
    private static String maskMath(String text, List<int[]> ranges) {
        char[] chars = text.toCharArray();
        for (int[] range : ranges) {
            for (int i = range[0]; i < range[3] && i < chars.length; i++) {
                if (chars[i] != '\n') {
                    chars[i] = 'a';
                }
            }
        }
        return new String(chars);
    }

    /**
     * 用掩码解析出的跨度作底，再把公式区域覆盖成
     * 定界符（标记）+ LaTeX 内容（{@link Style#MATH}）。
     */
    private static List<Span> overlayMath(List<Span> base, int length, List<int[]> ranges) {
        List<Span> out = new ArrayList<>();
        int index = 0;
        for (int[] range : ranges) {
            index = copyUntil(base, out, index, range[0]);
            if (range[1] > range[0]) {
                out.add(new Span(range[0], range[1], EnumSet.noneOf(Style.class), true));
            }
            if (range[2] > range[1]) {
                out.add(new Span(range[1], range[2], EnumSet.of(Style.MATH), false));
            }
            if (range[3] > range[2]) {
                out.add(new Span(range[2], range[3], EnumSet.noneOf(Style.class), true));
            }
        }
        copyUntil(base, out, index, length);
        return out;
    }

    /** 从 {@code index} 起，把起点小于 {@code limit} 的跨度裁剪后拷入，返回新的游标。 */
    private static int copyUntil(List<Span> base, List<Span> out, int index, int limit) {
        while (index < base.size()) {
            Span span = base.get(index);
            if (span.start() >= limit) {
                break;
            }
            int end = Math.min(span.end(), limit);
            if (end > span.start()) {
                out.add(new Span(span.start(), end, span.styles(), span.marker()));
            }
            if (span.end() > limit) {
                // 跨度跨过边界：保留剩余部分，下一次继续处理
                base.set(index, new Span(limit, span.end(), span.styles(), span.marker()));
                break;
            }
            index++;
        }
        return index;
    }

    /** 整段交给 flexmark 的行内解析。 */
    private static List<Span> parseWhole(String text) {
        List<Span> spans = new ArrayList<>();
        if (text.isEmpty()) {
            return spans;
        }
        Node root;
        synchronized (LOCK) {
            root = PARSER.parse(text);
        }
        collect(root, EnumSet.noneOf(Style.class), spans);
        return spans;
    }

    /**
     * 找出所有公式区域，返回 {@code {start, contentStart, contentEnd, end}}。
     *
     * <p>识别规则：</p>
     * <ul>
     *   <li>{@code $$...$$} 优先，可跨行，用于行内也能用的显示公式；</li>
     *   <li>{@code $...$} 为行内公式，不跨行；紧跟空白或紧接空白的不算，
     *       避免把“$5 和 $10”这类金额误判为公式；</li>
     *   <li>反斜杠转义的 {@code \$} 不算定界符。</li>
     * </ul>
     */
    static List<int[]> findMathRanges(String text) {
        List<int[]> ranges = new ArrayList<>();
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c != '$') {
                i++;
                continue;
            }
            // $$ ... $$
            if (i + 1 < n && text.charAt(i + 1) == '$') {
                int close = indexOfDoubleDollar(text, i + 2);
                if (close >= 0 && close > i + 2) {
                    ranges.add(new int[]{i, i + 2, close, close + 2});
                    i = close + 2;
                    continue;
                }
                i += 2;
                continue;
            }
            // $ ... $
            if (i + 1 >= n || Character.isWhitespace(text.charAt(i + 1))) {
                i++;
                continue;
            }
            int close = -1;
            for (int j = i + 1; j < n; j++) {
                char cj = text.charAt(j);
                if (cj == '\n') {
                    break;
                }
                if (cj == '\\') {
                    j++;
                    continue;
                }
                if (cj == '$') {
                    if (!Character.isWhitespace(text.charAt(j - 1))) {
                        close = j;
                    }
                    break;
                }
            }
            if (close > i + 1 && plausibleInlineMath(text, i + 1, close)) {
                ranges.add(new int[]{i, i + 1, close, close + 1});
                i = close + 1;
            } else {
                i++;
            }
        }
        return ranges;
    }

    /**
     * 行内公式的语义兜底：内容里出现中文或全角标点就不当公式。
     *
     * <p>中文排版里 {@code $} 很少成对出现，但一句话里出现两个金额时
     * （如“价格 $5 和 $10”），朴素的配对规则会把中间整段中文当成公式，
     * 结果吞掉正文。LaTeX 公式内容几乎都是 ASCII 命令与符号，
     * 因此用这条规则挡住误判；确实需要中文的公式改用 {@code $$...$$}。</p>
     */
    private static boolean plausibleInlineMath(String text, int start, int end) {
        for (int i = start; i < end && i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjkOrFullWidth(c)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isCjkOrFullWidth(char c) {
        if (c >= '\u4e00' && c <= '\u9fff') {
            return true;
        }
        // 扩展 A/B 区、注音、兼容汉字
        if (c >= '\u3400' && c <= '\u4dbf') {
            return true;
        }
        if (c >= '\uf900' && c <= '\ufaff') {
            return true;
        }
        // 中文标点、全角字符、全角空格
        return c >= '\u3000' && c <= '\u303f'
                || c >= '\uff00' && c <= '\uffef';
    }

    private static int indexOfDoubleDollar(String text, int from) {
        for (int j = from; j + 1 < text.length(); j++) {
            if (text.charAt(j) == '\\') {
                j++;
                continue;
            }
            if (text.charAt(j) == '$' && text.charAt(j + 1) == '$') {
                return j;
            }
        }
        return -1;
    }

    /** 公式区域的 LaTeX 源码（不含定界符）；不是公式返回 null。 */
    public static String mathSource(String text, Span span) {
        return text.substring(span.start(), span.end());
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
