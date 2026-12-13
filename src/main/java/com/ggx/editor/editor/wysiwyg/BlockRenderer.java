package com.ggx.editor.editor.wysiwyg;

import com.ggx.editor.utils.Range;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.scene.text.FontPosture;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextFlow;
import org.fxmisc.richtext.TextExt;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 把一个 {@link MarkdownBlock} 渲染成静态的 JavaFX 视图（非编辑态）。
 *
 * <p>只做渲染，绝不改写文档。块被点击时通过 {@code onActivate} 通知编辑器切换到该块的
 * 就地编辑状态。</p>
 */
public final class BlockRenderer {

    private final Path baseDir;
    private final Consumer<MarkdownBlock> onActivate;
    private final List<Range> searchHits;
    private final double bodySize;
    private final String fontFamily;
    private final Font bodyFont;

    /**
     * @param baseDir   文档所在目录，用于解析相对图片路径；可为 null
     * @param onActivate 点击块的激活回调；为 null 表示只读预览
     * @param searchHits 需要高亮的全局偏移区间，可为 null
     */
    public BlockRenderer(Path baseDir, Consumer<MarkdownBlock> onActivate, List<Range> searchHits) {
        this(baseDir, onActivate, searchHits, DEFAULT_BODY_SIZE, null);
    }

    /**
     * @param bodySize   正文字号，来自设置的字号
     * @param fontFamily 正文字体，来自设置的字体；null 表示自动选择
     */
    public BlockRenderer(Path baseDir, Consumer<MarkdownBlock> onActivate, List<Range> searchHits,
                         double bodySize, String fontFamily) {
        this.baseDir = baseDir;
        this.onActivate = onActivate;
        this.searchHits = searchHits == null ? List.of() : searchHits;
        this.bodySize = Math.max(12, bodySize);
        this.fontFamily = fontFamily;
        this.bodyFont = Font.font(resolveFamily("", fontFamily), this.bodySize);
    }

    public Node render(MarkdownDocument document, MarkdownBlock block) {
        Node content = switch (block.type()) {
            case BLANK -> blankBlock();
            case HEADING -> headingBlock(document, block);
            case SETEXT_HEADING -> setextHeadingBlock(document, block);
            case PARAGRAPH -> paragraphBlock(document, block);
            case BULLET_ITEM -> listBlock(document, block, false);
            case ORDERED_ITEM -> listBlock(document, block, false);
            case TASK_ITEM -> listBlock(document, block, true);
            case QUOTE -> quoteBlock(document, block);
            case FENCED_CODE -> codeBlock(document, block);
            case TABLE -> tableBlock(document, block);
            case IMAGE -> imageBlock(block);
            case THEMATIC_BREAK -> thematicBreakBlock();
            case HTML -> htmlBlock(document, block);
        };
        StackPane wrapper = new StackPane(content);
        wrapper.setAlignment(Pos.TOP_LEFT);
        // 空白块只是一条透明的 Region；不做 pickup-on-bounds 的话
        // 鼠标点上去没有任何节点接收事件，用户就无法在空行处插入内容。
        wrapper.setPickOnBounds(true);
        wrapper.getStyleClass().add("md-block");
        wrapper.getStyleClass().add("md-block-" + block.type().name().toLowerCase());
        wrapper.setPadding(paddingFor(block));
        if (onActivate != null) {
            wrapper.setOnMousePressed(event -> {
                if (event.getTarget() instanceof CheckBox) {
                    return;
                }
                onActivate.accept(block);
                event.consume();
            });
        }
        return wrapper;
    }

    private static Insets paddingFor(MarkdownBlock block) {
        return switch (block.type()) {
            case BLANK -> new Insets(4, 16, 4, 16);
            case HEADING, SETEXT_HEADING -> new Insets(10, 16, 2, 16);
            default -> new Insets(2, 16, 2, 16);
        };
    }

    private Node blankBlock() {
        // 空行也要有足够的点击高度，否则很难点中
        Region spacer = new Region();
        spacer.setMinHeight(22);
        spacer.setPrefHeight(22);
        return spacer;
    }

    private Node headingBlock(MarkdownDocument document, MarkdownBlock block) {
        String source = document.line(block.startLine());
        String content = stripAtxHeading(source);
        TextFlow flow = inlineFlow(content, document.blockStart(block) + prefixLength(source),
                headingFont(block.headingLevel()));
        flow.getStyleClass().addAll("md-textflow", "md-h" + block.headingLevel());
        VBox box = new VBox(flow);
        if (block.headingLevel() <= 2) {
            box.getStyleClass().add("md-heading-rule");
        }
        return box;
    }

    private Node setextHeadingBlock(MarkdownDocument document, MarkdownBlock block) {
        String content = document.line(block.startLine());
        TextFlow flow = inlineFlow(content, document.blockStart(block),
                headingFont(block.headingLevel()));
        flow.getStyleClass().addAll("md-textflow", "md-h" + block.headingLevel());
        return new VBox(flow);
    }

    private Node paragraphBlock(MarkdownDocument document, MarkdownBlock block) {
        String first = document.line(block.startLine());
        return continuationFlow(document, block, first);
    }

    private Node listBlock(MarkdownDocument document, MarkdownBlock block, boolean task) {
        String firstLine = document.line(block.startLine());
        int contentOffset = contentOffset(firstLine);
        String body = firstLine.substring(Math.min(contentOffset, firstLine.length()));
        // 按缩进层级左缩进，嵌套列表才不会和顶层并排
        int indent = indentWidth(firstLine);

        if (task) {
            CheckBox box = new CheckBox();
            box.setSelected(block.taskChecked());
            box.setMouseTransparent(true);
            HBox row = new HBox(8, box, continuationFlow(document, block, body, contentOffset));
            row.setAlignment(Pos.TOP_LEFT);
            row.setPadding(new Insets(0, 0, 0, indent * 12));
            HBox.setHgrow(row.getChildren().get(1), Priority.ALWAYS);
            return row;
        }

        boolean ordered = block.type() == MarkdownBlock.Type.ORDERED_ITEM;
        Label bulletLabel = new Label(ordered ? block.marker() : "\u2022");
        bulletLabel.getStyleClass().add("md-bullet");
        bulletLabel.setMinWidth(ordered ? 28 : 18);
        bulletLabel.setAlignment(ordered ? Pos.TOP_RIGHT : Pos.TOP_CENTER);

        HBox row = new HBox(6, bulletLabel, continuationFlow(document, block, body, contentOffset));
        row.setAlignment(Pos.TOP_LEFT);
        row.setPadding(new Insets(0, 0, 0, indent * 12));
        HBox.setHgrow(row.getChildren().get(1), Priority.ALWAYS);
        return row;
    }

    private Node quoteBlock(MarkdownDocument document, MarkdownBlock block) {
        VBox content = new VBox(2);
        for (int line = block.startLine(); line <= block.endLine(); line++) {
            String source = document.line(line);
            String body = stripQuote(source);
            int offset = document.lineStart(line) + (source.length() - body.length());
            content.getChildren().add(inlineFlow(body, offset));
        }
        content.getStyleClass().add("md-quote-content");

        Region bar = new Region();
        bar.getStyleClass().add("md-quote-bar");
        bar.setMinWidth(3);
        bar.setPrefWidth(3);
        bar.setMaxHeight(Double.MAX_VALUE);

        HBox box = new HBox(12, bar, content);
        box.getStyleClass().add("md-quote");
        HBox.setHgrow(content, Priority.ALWAYS);
        return box;
    }

    private Node codeBlock(MarkdownDocument document, MarkdownBlock block) {
        int from = block.startLine() + 1;
        int to = block.endLine();
        // 结尾围栏属于块内最后一行且不是内容
        if (to > from - 1 && isFenceLine(document.line(to))) {
            to--;
        }
        StringBuilder code = new StringBuilder();
        for (int line = from; line <= to; line++) {
            if (line > from) {
                code.append('\n');
            }
            code.append(document.line(line));
        }
        Label label = new Label(code.toString());
        label.getStyleClass().add("md-code");
        label.setWrapText(true);
        label.setMaxWidth(Double.MAX_VALUE);

        VBox box = new VBox(label);
        box.getStyleClass().add("md-code-box");
        if (!block.info().isEmpty()) {
            Label badge = new Label(block.info());
            badge.getStyleClass().add("md-code-lang");
            StackPane header = new StackPane(badge);
            StackPane.setAlignment(badge, Pos.CENTER_RIGHT);
            header.getStyleClass().add("md-code-header");
            box.getChildren().add(0, header);
        }
        return box;
    }

    private Node tableBlock(MarkdownDocument document, MarkdownBlock block) {
        List<String> rows = new ArrayList<>();
        for (int line = block.startLine(); line <= block.endLine(); line++) {
            rows.add(document.line(line));
        }
        GridPane grid = new GridPane();
        grid.getStyleClass().add("md-table");
        // 不要被外层 StackPane 拉伸，否则右侧会多出一条空白边框
        grid.setMaxWidth(Region.USE_PREF_SIZE);
        grid.setMaxHeight(Region.USE_PREF_SIZE);
        if (rows.size() < 2) {
            return new Label(String.join("\n", rows));
        }
        List<String> header = splitRow(rows.get(0));
        List<String> alignments = block.tableAlignments();
        int columns = Math.max(header.size(), alignments.size());
        for (int column = 0; column < columns; column++) {
            String text = column < header.size() ? header.get(column) : "";
            TextFlow cell = inlineFlow(text, 0);
            cell.getStyleClass().add("md-th");
            StackPane holder = new StackPane(cell);
            holder.getStyleClass().addAll("md-cell", "md-cell-header");
            holder.setAlignment(alignmentOf(alignments, column));
            grid.add(holder, column, 0);
        }
        int rowIndex = 1;
        for (int i = 2; i < rows.size(); i++) {
            List<String> cells = splitRow(rows.get(i));
            for (int column = 0; column < columns; column++) {
                String text = column < cells.size() ? cells.get(column) : "";
                TextFlow cell = inlineFlow(text, 0);
                StackPane holder = new StackPane(cell);
                holder.getStyleClass().add("md-cell");
                holder.setAlignment(alignmentOf(alignments, column));
                grid.add(holder, column, rowIndex);
            }
            rowIndex++;
        }
        return grid;
    }

    private static Pos alignmentOf(List<String> alignments, int column) {
        String value = column < alignments.size() ? alignments.get(column) : "none";
        return switch (value) {
            case "center" -> Pos.CENTER;
            case "right" -> Pos.CENTER_RIGHT;
            default -> Pos.CENTER_LEFT;
        };
    }

    private Node imageBlock(MarkdownBlock block) {
        Image image = loadImage(block.imageSrc());
        if (image == null) {
            Label fallback = new Label("\uD83D\uDDBC " + (block.imageAlt().isEmpty()
                    ? block.imageSrc() : block.imageAlt()));
            fallback.getStyleClass().add("md-image-missing");
            return fallback;
        }
        ImageView view = new ImageView(image);
        view.setPreserveRatio(true);
        view.setSmooth(true);
        view.setFitWidth(Math.min(image.getWidth(), 640));
        StackPane holder = new StackPane(view);
        holder.getStyleClass().add("md-image");
        StackPane.setAlignment(view, Pos.CENTER_LEFT);
        return holder;
    }

    private Image loadImage(String src) {
        if (src == null || src.isEmpty()) {
            return null;
        }
        try {
            if (src.startsWith("http://") || src.startsWith("https://")) {
                return new Image(src, 640, 0, true, true, true);
            }
            if (baseDir == null) {
                return null;
            }
            Path path = baseDir.resolve(src).normalize();
            if (!Files.isReadable(path)) {
                return null;
            }
            return new Image(new File(path.toString()).toURI().toString());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private Node thematicBreakBlock() {
        Region line = new Region();
        line.getStyleClass().add("md-hr");
        line.setMinHeight(2);
        line.setPrefHeight(2);
        line.setMaxWidth(Double.MAX_VALUE);
        VBox box = new VBox(line);
        box.setPadding(new Insets(6, 0, 6, 0));
        return box;
    }

    private Node htmlBlock(MarkdownDocument document, MarkdownBlock block) {
        StringBuilder raw = new StringBuilder();
        for (int line = block.startLine(); line <= block.endLine(); line++) {
            if (line > block.startLine()) {
                raw.append('\n');
            }
            raw.append(document.line(line));
        }
        Label label = new Label(raw.toString());
        label.getStyleClass().add("md-html");
        label.setWrapText(true);
        return label;
    }

    private TextFlow continuationFlow(MarkdownDocument document, MarkdownBlock block, String firstBody) {
        return continuationFlow(document, block, firstBody, 0);
    }

    private TextFlow continuationFlow(MarkdownDocument document, MarkdownBlock block,
                                      String firstBody, int firstBodyOffset) {
        TextFlow flow = new TextFlow();
        flow.getStyleClass().add("md-textflow");
        int offset = document.lineStart(block.startLine());
        for (int line = block.startLine(); line <= block.endLine(); line++) {
            String body;
            int bodyOffset;
            if (line == block.startLine()) {
                body = firstBody;
                bodyOffset = firstBodyOffset > 0
                        ? offset + firstBodyOffset
                        : offset + (document.line(line).length() - firstBody.length());
            } else {
                String raw = document.line(line);
                int strip = indentWidth(raw);
                body = raw.substring(Math.min(strip, raw.length()));
                bodyOffset = document.lineStart(line) + strip;
            }
            TextFlow part = inlineFlow(body, bodyOffset);
            flow.getChildren().addAll(part.getChildren());
            if (line < block.endLine()) {
                TextExt space = new TextExt(" ");
                flow.getChildren().add(space);
            }
        }
        return flow;
    }

    private TextFlow inlineFlow(String source, int globalOffset) {
        return inlineFlow(source, globalOffset, bodyFont);
    }

    private TextFlow inlineFlow(String source, int globalOffset, Font baseFont) {
        TextFlow flow = new TextFlow();
        for (InlineMarkdown.Span span : InlineMarkdown.parse(source)) {
            if (span.marker()) {
                continue;
            }
            String text = span.text(source);
            if (text.isEmpty()) {
                continue;
            }
            TextExt node = new TextExt(text);
            node.setFont(fontFor(span, baseFont));
            applyStyle(node, span);
            if (isSearchHit(globalOffset + span.start(), globalOffset + span.end())) {
                node.getStyleClass().add("md-search-hit");
            }
            flow.getChildren().add(node);
        }
        return flow;
    }

    /** 正文默认字号；标题按相对比例缩放，设置里改字号时整体等比变化。 */
    private static final double DEFAULT_BODY_SIZE = 15;

    private Font headingFont(int level) {
        double scale = switch (level) {
            case 1 -> 2.0;
            case 2 -> 1.6;
            case 3 -> 1.33;
            case 4 -> 1.13;
            case 5 -> 1.0;
            default -> 0.93;
        };
        return Font.font(resolveFamily("", fontFamily), FontWeight.BOLD, bodySize * scale);
    }

    /** 编辑态的行内字体：基于当前正文字号，供 WysiwygEditorPane 复用。 */
    public Font bodyFont() {
        return bodyFont;
    }

    public double bodySize() {
        return bodySize;
    }

    /** 行内样式叠加在基础字体上：粗体、斜体、等宽。 */
    private Font fontFor(InlineMarkdown.Span span, Font base) {
        boolean strong = span.styles().contains(InlineMarkdown.Style.STRONG);
        boolean em = span.styles().contains(InlineMarkdown.Style.EM);
        boolean code = span.styles().contains(InlineMarkdown.Style.CODE);
        FontWeight weight = strong || base.getStyle().toLowerCase().contains("bold")
                ? FontWeight.BOLD : FontWeight.NORMAL;
        FontPosture posture = em ? FontPosture.ITALIC : FontPosture.REGULAR;
        String family = code ? resolveFamily("mono", null) : base.getFamily();
        return Font.font(family, weight, posture, base.getSize());
    }

    private static String resolveFamily(String kind, String preferred) {
        List<String> installed = Font.getFamilies();
        if (preferred != null && !preferred.isBlank() && installed.contains(preferred)) {
            return preferred;
        }
        List<String> candidates = kind.equals("mono")
                ? List.of("Consolas", "DejaVu Sans Mono", "Lucida Console", "Monospaced")
                : List.of("Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC",
                "Microsoft YaHei", "PingFang SC", "DejaVu Sans", "SansSerif");
        for (String candidate : candidates) {
            if (installed.contains(candidate)) {
                return candidate;
            }
        }
        return kind.equals("mono") ? "Monospaced" : Font.getDefault().getFamily();
    }

    private boolean isSearchHit(int start, int end) {
        for (Range hit : searchHits) {
            if (start < hit.end && end > hit.start) {
                return true;
            }
        }
        return false;
    }

    private static void applyStyle(TextExt node, InlineMarkdown.Span span) {
        for (InlineMarkdown.Style style : span.styles()) {
            switch (style) {
                case STRONG -> node.getStyleClass().add("md-strong");
                case EM -> node.getStyleClass().add("md-em");
                case DEL -> node.getStyleClass().add("md-del");
                case CODE -> node.getStyleClass().add("md-code-inline");
                case LINK -> node.getStyleClass().add("md-link");
                case IMAGE -> node.getStyleClass().add("md-link");
                case ESCAPED -> node.getStyleClass().add("md-escaped");
                case TEXT -> {
                }
            }
        }
    }

    // ---- 文本工具 ----

    static String stripAtxHeading(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        while (i < line.length() && line.charAt(i) == '#') {
            i++;
        }
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        String body = line.substring(Math.min(i, line.length()));
        // 去掉可选的收尾 #
        return body.replaceFirst("\\s+#+\\s*$", "");
    }

    static int prefixLength(String line) {
        return line.length() - stripAtxHeading(line).length();
    }

    static String stripQuote(String line) {
        String s = line;
        int i = 0;
        while (i < 3 && i < s.length() && s.charAt(i) == ' ') {
            i++;
        }
        if (i < s.length() && s.charAt(i) == '>') {
            i++;
            if (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
                i++;
            }
        }
        return s.substring(Math.min(i, s.length()));
    }

    static int contentOffset(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        if (i < line.length() && (line.charAt(i) == '-' || line.charAt(i) == '*'
                || line.charAt(i) == '+')) {
            i++;
        } else {
            while (i < line.length() && Character.isDigit(line.charAt(i))) {
                i++;
            }
            if (i < line.length() && (line.charAt(i) == '.' || line.charAt(i) == ')')) {
                i++;
            }
        }
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        // 任务列表的 [x] 属于标记
        if (i + 2 < line.length() && line.charAt(i) == '['
                && (line.charAt(i + 1) == ' ' || line.charAt(i + 1) == 'x'
                || line.charAt(i + 1) == 'X') && line.charAt(i + 2) == ']') {
            i += 3;
            while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
                i++;
            }
        }
        return i;
    }

    static int indentWidth(String line) {
        int width = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == ' ') {
                width++;
            } else if (c == '\t') {
                width += 4;
            } else {
                break;
            }
        }
        return width;
    }

    static boolean isFenceLine(String line) {
        String t = line.trim();
        if (t.length() < 3) {
            return false;
        }
        char first = t.charAt(0);
        if (first != '`' && first != '~') {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) != first) {
                return false;
            }
        }
        return true;
    }

    static List<String> splitRow(String line) {
        String s = line.trim();
        if (s.startsWith("|")) {
            s = s.substring(1);
        }
        if (s.endsWith("|")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length() && s.charAt(i + 1) == '|') {
                current.append('|');
                i++;
            } else if (c == '|') {
                cells.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        cells.add(current.toString().trim());
        return cells;
    }
}
