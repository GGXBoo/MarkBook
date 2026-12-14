package com.ggx.markbook.keyword;

import com.ggx.markbook.utils.Range;
import com.vladsch.flexmark.ext.anchorlink.AnchorLinkExtension;
import com.vladsch.flexmark.ext.footnotes.FootnoteExtension;
import com.vladsch.flexmark.ext.gfm.issues.GfmIssuesExtension;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.parser.ParserEmulationProfile;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.misc.Extension;
import jfx.incubator.scene.control.richtext.SyntaxDecorator;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.CodeTextModel;
import jfx.incubator.scene.control.richtext.model.RichParagraph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 把 flexmark 计算出的 Markdown 样式区间转换成 OpenJFX RichTextArea 的
 * {@link RichParagraph}。源码模式的 CodeArea 通过 {@link SyntaxDecorator}
 * 按段落调用本类。
 *
 * <p>模型里的每个段落对应源码的一行，{@link MarkdownSyntaxHighlighter}
 * 的偏移量按整篇文本（含换行符）计算，这里按行裁剪并拆成带样式名的文本段。</p>
 */
public class MarkdownSourceDecorator implements SyntaxDecorator {

    private final Parser parser;
    private MarkdownSyntaxHighlighter.Result cached;
    private String cachedText;
    private List<Range> searchHits = List.of();

    public MarkdownSourceDecorator() {
        MutableDataSet options = new MutableDataSet();
        options.setFrom(ParserEmulationProfile.MARKDOWN);
        List<Extension> extensions = new ArrayList<>();
        extensions.add(TablesExtension.create());
        extensions.add(AnchorLinkExtension.create());
        extensions.add(FootnoteExtension.create());
        extensions.add(GfmIssuesExtension.create());
        options.set(Parser.EXTENSIONS, extensions);
        parser = Parser.builder(options).build();
    }

    @Override
    public RichParagraph createRichParagraph(CodeTextModel model, int index) {
        MarkdownSyntaxHighlighter.Result result = resultFor(model);
        String plain = model.getPlainText(index);
        int lineStart = result.lineStart(index);
        int lineEnd = lineStart + plain.length();

        RichParagraph.Builder builder = RichParagraph.builder();

        if (plain.isEmpty()) {
            builder.addSegment("");
        } else {
            // 收集与当前行相交的所有字符样式区间边界
            List<Integer> cuts = new ArrayList<>();
            cuts.add(lineStart);
            cuts.add(lineEnd);
            for (MarkdownSyntaxHighlighter.StyleRange range : result.styleRanges()) {
                if (range.end() <= lineStart) {
                    continue;
                }
                if (range.begin() >= lineEnd) {
                    break;
                }
                cuts.add(Math.max(lineStart, range.begin()));
                cuts.add(Math.min(lineEnd, range.end()));
            }
            cuts.sort(Integer::compareTo);

            int previous = cuts.get(0);
            for (int i = 1; i < cuts.size(); i++) {
                int next = cuts.get(i);
                if (next <= previous) {
                    continue;
                }
                long bits = 0;
                int mid = previous;
                for (MarkdownSyntaxHighlighter.StyleRange range : result.styleRanges()) {
                    if (range.begin() >= next) {
                        break;
                    }
                    if (range.begin() <= mid && range.end() > mid) {
                        bits |= range.styleBits();
                    }
                }
                String text = plain.substring(previous - lineStart, next - lineStart);
                Collection<String> classes = result.classesFor(bits);
                if (classes.isEmpty()) {
                    builder.addSegment(text);
                } else {
                    builder.addWithStyleNames(text, classes.toArray(new String[0]));
                }
                previous = next;
            }
        }

        // 行级样式（代码块、表格、HTML 块）用带样式名的背景高亮表示
        for (MarkdownSyntaxHighlighter.StyleRange range : result.lineStyleRanges()) {
            if (index >= range.begin() && index < range.end()) {
                for (String css : result.classesFor(range.styleBits())) {
                    builder.addHighlight(0, plain.length(), "line-" + css);
                }
            }
        }

        // 搜索命中：按当前行裁剪后添加高亮路径
        for (Range hit : searchHits) {
            if (hit == null || hit.end <= hit.start || hit.end <= lineStart || hit.start >= lineEnd) {
                continue;
            }
            int from = Math.max(lineStart, hit.start) - lineStart;
            int to = Math.min(lineEnd, hit.end) - lineStart;
            if (to > from) {
                builder.addHighlight(from, to - from, "hit");
            }
        }

        return builder.build();
    }

    /** 更新搜索命中区间；调用方随后应触发一次样式刷新。 */
    public void setSearchHits(List<Range> hits) {
        List<Range> next = hits == null ? List.of() : List.copyOf(hits);
        if (next.equals(searchHits)) {
            return;
        }
        searchHits = next;
        // 强制下一次取段落时重新计算并应用新的命中样式
        cached = null;
        cachedText = null;
    }

    @Override
    public void handleChange(CodeTextModel m, TextPos start, TextPos end,
                             int charsTop, int linesAdded, int charsBottom) {
        // 文本变化后样式需要重算；真正计算推迟到下一次按段落取样式时
        cached = null;
        cachedText = null;
    }

    private MarkdownSyntaxHighlighter.Result resultFor(CodeTextModel model) {
        String text = plainText(model);
        if (cached == null || !text.equals(cachedText)) {
            cachedText = text;
            cached = MarkdownSyntaxHighlighter.compute(text, parser.parse(text), null);
        }
        return cached;
    }

    /** 从模型拼出完整文本（段落之间用 \n 连接）。 */
    private static String plainText(CodeTextModel model) {
        int count = model.size();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(model.getPlainText(i));
        }
        return sb.toString();
    }
}
