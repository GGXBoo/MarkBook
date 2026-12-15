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
            List<MarkdownSyntaxHighlighter.StyleRange> ranges = result.styleRanges();
            // 按 begin 排序的区间，二分跳过所有完全在当前行之前的部分，
            // 避免大文档下每行都从头扫描几十万个区间（O(行数 × 区间数)）。
            int firstRange = firstRangeEndingAfter(ranges, lineStart);
            List<MarkdownSyntaxHighlighter.StyleRange> lineRanges = new ArrayList<>();
            for (int i = firstRange; i < ranges.size(); i++) {
                MarkdownSyntaxHighlighter.StyleRange range = ranges.get(i);
                if (range.begin() >= lineEnd) {
                    break;
                }
                lineRanges.add(range);
            }
            // 收集与当前行相交的所有字符样式区间边界
            List<Integer> cuts = new ArrayList<>();
            cuts.add(lineStart);
            cuts.add(lineEnd);
            for (MarkdownSyntaxHighlighter.StyleRange range : lineRanges) {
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
                for (MarkdownSyntaxHighlighter.StyleRange range : lineRanges) {
                    if (range.begin() > mid) {
                        break;
                    }
                    if (range.end() > mid) {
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
        List<MarkdownSyntaxHighlighter.StyleRange> lineStyleRanges = result.lineStyleRanges();
        int firstLineRange = firstLineRangeContaining(lineStyleRanges, index);
        for (int i = firstLineRange; i < lineStyleRanges.size(); i++) {
            MarkdownSyntaxHighlighter.StyleRange range = lineStyleRanges.get(i);
            if (range.begin() > index) {
                break;
            }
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

    /** 第一个 end > offset 的区间下标（区间按 begin 升序）。 */
    private static int firstRangeEndingAfter(
            List<MarkdownSyntaxHighlighter.StyleRange> ranges, int offset) {
        int low = 0;
        int high = ranges.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (ranges.get(mid).end() <= offset) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }

    /** 行样式区间按 begin 升序，找第一个 begin > index 之前可能的起点。 */
    private static int firstLineRangeContaining(
            List<MarkdownSyntaxHighlighter.StyleRange> ranges, int index) {
        int low = 0;
        int high = ranges.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (ranges.get(mid).end() <= index) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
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
        // 缓存失效由 handleChange/setSearchHits 负责。
        // 不能每次调用都重建整篇文本做比较：CodeArea 设置文本时会逐行
        // 调用本方法，对 5MB 文档就是“每行重建 3MB 字符串”的平方级开销，
        // 打开大文件会直接卡死。
        if (cached != null) {
            return cached;
        }
        String text = plainText(model);
        cachedText = text;
        cached = MarkdownSyntaxHighlighter.compute(text, parser.parse(text), null);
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
