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
import javafx.application.Platform;
import jfx.incubator.scene.control.richtext.SyntaxDecorator;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.CodeTextModel;
import jfx.incubator.scene.control.richtext.model.RichParagraph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 把 flexmark 计算出的 Markdown 样式区间转换成 OpenJFX RichTextArea 的
 * {@link RichParagraph}。源码模式的 CodeArea 通过 {@link SyntaxDecorator}
 * 按段落调用本类。
 *
 * <p>模型里的每个段落对应源码的一行，{@link MarkdownSyntaxHighlighter}
 * 的偏移量按整篇文本（含换行符）计算，这里按行裁剪并拆成带样式名的文本段。</p>
 *
 * <p>大文档的 flexmark 解析与高亮计算放在后台线程完成：首次进入源码模式或
 * 编辑停顿后先以纯文本显示，计算完成后通过 {@code onStylesReady} 回调在
 * JavaFX 线程触发一次样式刷新，避免在 UI 线程同步解析几 MB 文本造成卡顿。</p>
 */
public class MarkdownSourceDecorator implements SyntaxDecorator {

    /** 不超过这个字符数的文本同步计算高亮，保证小文档样式即时出现。 */
    private static final int SYNC_PARSE_LIMIT = 80_000;

    private final MutableDataSet parserOptions;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "markbook-source-highlight");
        thread.setDaemon(true);
        return thread;
    });
    /** 每次文本变化递增；后台任务完成时比对，丢弃过期结果。 */
    private final AtomicLong generation = new AtomicLong();

    private volatile List<Range> searchHits = List.of();
    private volatile Runnable onStylesReady = () -> {
    };

    /** 以下字段只在 JavaFX 线程读写。 */
    private MarkdownSyntaxHighlighter.Result cached;
    private int[] lineStarts = new int[]{0};

    public MarkdownSourceDecorator() {
        MutableDataSet options = new MutableDataSet();
        options.setFrom(ParserEmulationProfile.MARKDOWN);
        List<Extension> extensions = new ArrayList<>();
        extensions.add(TablesExtension.create());
        extensions.add(AnchorLinkExtension.create());
        extensions.add(FootnoteExtension.create());
        extensions.add(GfmIssuesExtension.create());
        options.set(Parser.EXTENSIONS, extensions);
        parserOptions = options;
    }

    /** 样式（重新）计算完成后的回调，在 JavaFX 线程调用。 */
    public void setOnStylesReady(Runnable callback) {
        this.onStylesReady = callback == null ? () -> {
        } : callback;
    }

    /** 丢弃已缓存的样式（文本即将整体替换时调用，避免旧样式错位显示）。 */
    public void reset() {
        cached = null;
        generation.incrementAndGet();
    }

    /**
     * 设置整篇文本并触发高亮计算。
     *
     * <p>小文档同步计算；大文档清空缓存后在后台计算，期间段落以纯文本显示。</p>
     */
    public void setText(String text) {
        String value = text == null ? "" : text;
        lineStarts = computeLineStarts(value);
        long gen = generation.incrementAndGet();
        if (value.length() <= SYNC_PARSE_LIMIT) {
            cached = compute(value);
            return;
        }
        cached = null;
        worker.submit(() -> {
            if (generation.get() != gen) {
                return;
            }
            MarkdownSyntaxHighlighter.Result result = compute(value);
            Platform.runLater(() -> {
                if (generation.get() != gen) {
                    return;
                }
                cached = result;
                onStylesReady.run();
            });
        });
    }

    private MarkdownSyntaxHighlighter.Result compute(String text) {
        Parser parser = Parser.builder(parserOptions).build();
        return MarkdownSyntaxHighlighter.compute(text, parser.parse(text), null);
    }

    @Override
    public RichParagraph createRichParagraph(CodeTextModel model, int index) {
        MarkdownSyntaxHighlighter.Result result = cached;
        String plain = model.getPlainText(index);
        RichParagraph.Builder builder = RichParagraph.builder();

        if (result != null) {
            int lineStart = result.lineStart(index);
            int lineEnd = lineStart + plain.length();
            if (plain.isEmpty()) {
                builder.addSegment("");
            } else {
                appendCharacterStyles(builder, result, plain, lineStart, lineEnd);
            }
            appendLineStyles(builder, result, plain, index);
            appendSearchHighlights(builder, plain, lineStart, lineEnd);
        } else {
            // 高亮还在后台计算（或刚编辑、等待重算）：先返回纯文本，
            // 样式就绪后由回调触发样式刷新。
            builder.addSegment(plain);
            int lineStart = lineStartAt(index);
            if (lineStart >= 0) {
                appendSearchHighlights(builder, plain, lineStart, lineStart + plain.length());
            }
        }
        return builder.build();
    }

    private void appendCharacterStyles(RichParagraph.Builder builder,
                                       MarkdownSyntaxHighlighter.Result result,
                                       String plain, int lineStart, int lineEnd) {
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

    private void appendLineStyles(RichParagraph.Builder builder,
                                  MarkdownSyntaxHighlighter.Result result,
                                  String plain, int index) {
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
    }

    private void appendSearchHighlights(RichParagraph.Builder builder, String plain,
                                        int lineStart, int lineEnd) {
        List<Range> hits = searchHits;
        if (hits.isEmpty()) {
            return;
        }
        for (Range hit : hits) {
            if (hit == null || hit.end <= hit.start || hit.end <= lineStart || hit.start >= lineEnd) {
                continue;
            }
            int from = Math.max(lineStart, hit.start) - lineStart;
            int to = Math.min(lineEnd, hit.end) - lineStart;
            if (to > from) {
                builder.addHighlight(from, to - from, "hit");
            }
        }
    }

    private int lineStartAt(int line) {
        if (line < 0 || line >= lineStarts.length) {
            return -1;
        }
        return lineStarts[line];
    }

    private static int[] computeLineStarts(String text) {
        int lineCount = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lineCount++;
            }
        }
        int[] starts = new int[lineCount];
        int line = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                starts[line++] = i + 1;
            }
        }
        return starts;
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

    /** 更新搜索命中区间：只影响叠加高亮层，不需要重新解析全文。 */
    public void setSearchHits(List<Range> hits) {
        List<Range> next = hits == null ? List.of() : List.copyOf(hits);
        if (!next.equals(searchHits)) {
            searchHits = next;
        }
    }

    @Override
    public void handleChange(CodeTextModel m, TextPos start, TextPos end,
                             int charsTop, int linesAdded, int charsBottom) {
        // 文本已变化：旧样式区间不再对应，立即丢弃；重算在后台进行，
        // 由调用方在合适时机通过 setText 提交新文本。
        cached = null;
        generation.incrementAndGet();
    }
}
