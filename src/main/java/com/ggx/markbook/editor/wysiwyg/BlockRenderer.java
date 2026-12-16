package com.ggx.markbook.editor.wysiwyg;

import com.ggx.markbook.utils.Range;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.effect.BlendMode;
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
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontPosture;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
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
     * 搜索命中底色。
     *
     * <p>{@link TextExt} 的背景色是 Java 属性，CSS 的 {@code -fx-background-color}
     * 对它无效（实测为 {@code null}），所以只能用代码下发。只改文字颜色看不出
     * 高亮效果，这正是“搜索没有高亮”的直接原因。</p>
     */
    static final Color SEARCH_HIT_BG = Color.web("#ffe9a8");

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
            case MATH -> mathBlock(document, block);
        };
        StackPane wrapper = new HighlightPane(content);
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

    /**
     * 静态视图的块容器，在内容下方垫一层 Canvas 画搜索命中底色。
     *
     * <p>为什么不用 {@code TextExt.setBackgroundColor}：这个属性只有 RichTextFX
     * 自己的 {@code TextFlowExt} 才会绘制，普通 {@code TextFlow} 完全忽略它。
     * 实测静态视图里把背景色设成 {@code #ffe9a8} 后，截图里黄色像素为 0；
     * 同样代码在编辑控件里却有 338 个像素——因为编辑控件内部用的是 TextFlowExt。
     * 所以静态视图只能自己画。</p>
     *
     * <p>只在布局后重绘，不改动文本节点本身，因此不影响排版与点击。<p>
     */
    private static final class HighlightPane extends StackPane {

        private final Canvas canvas = new Canvas();

        HighlightPane(Node content) {
            super(content);
            canvas.setManaged(false);
            canvas.setMouseTransparent(true);
            // Canvas 必须盖在内容之上：表格、表头单元格有完全不透明的底色，
            // 垫在下层的高亮会被整片盖住（实测表格里命中无黄底，其余块正常）。
            // 叠在上层也不能遮挡文字，所以用 MULTIPLY 混合：
            // 白底 × 黄 = 黄（看到高亮），深色文字 × 黄 仍为深色（不遮字）。
            canvas.setBlendMode(BlendMode.MULTIPLY);
            getChildren().add(canvas);
        }

        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            // Canvas 是 unmanaged 子节点，StackPane 不会给它定位（layoutX/Y 恒为 0）。
            // 不手动定位的话，内容区原点与 Canvas 原点差一个内边距，
            // 高亮会整体向左/向上偏移（实测偏 16px / 2px）。
            canvas.relocate(getInsets().getLeft(), getInsets().getTop());
            repaint();
        }

        private void repaint() {
            double width = getWidth() - getInsets().getLeft() - getInsets().getRight();
            double height = getHeight() - getInsets().getTop() - getInsets().getBottom();
            if (width <= 0 || height <= 0) {
                return;
            }
            if (canvas.getWidth() != width || canvas.getHeight() != height) {
                canvas.setWidth(width);
                canvas.setHeight(height);
            }
            double x0 = getInsets().getLeft();
            double y0 = getInsets().getTop();
            GraphicsContext g = canvas.getGraphicsContext2D();
            g.clearRect(0, 0, width, height);
            g.setFill(SEARCH_HIT_BG);
            paint(g, this, x0, y0);
        }

        private void paint(GraphicsContext g, Node node, double x0, double y0) {
            if (node instanceof Text text
                    && text.getStyleClass().contains("md-search-hit")
                    && text.getText() != null && !text.getText().isEmpty()) {
                Bounds b = sceneToLocal(text.localToScene(text.getBoundsInLocal()));
                g.fillRect(b.getMinX() - x0, b.getMinY() - y0, b.getWidth(), b.getHeight());
            }
            if (node instanceof Parent parent) {
                for (Node child : parent.getChildrenUnmodifiable()) {
                    paint(g, child, x0, y0);
                }
            }
        }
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
        List<Integer> headerOffsets = splitRowOffsets(rows.get(0));
        List<String> alignments = block.tableAlignments();
        int columns = Math.max(header.size(), alignments.size());
        int headerLineStart = document.lineStart(block.startLine());
        for (int column = 0; column < columns; column++) {
            String text = column < header.size() ? header.get(column) : "";
            // 单元格偏移必须换算成文档全局偏移，否则搜索命中会标错位置
            int cellOffset = headerLineStart + cellStart(headerOffsets, column);
            TextFlow cell = inlineFlow(text, cellOffset);
            cell.getStyleClass().add("md-th");
            StackPane holder = new StackPane(cell);
            holder.getStyleClass().addAll("md-cell", "md-cell-header");
            holder.setAlignment(alignmentOf(alignments, column));
            grid.add(holder, column, 0);
        }
        int rowIndex = 1;
        for (int i = 2; i < rows.size(); i++) {
            List<String> cells = splitRow(rows.get(i));
            List<Integer> cellOffsets = splitRowOffsets(rows.get(i));
            int lineStart = document.lineStart(block.startLine() + i);
            for (int column = 0; column < columns; column++) {
                String text = column < cells.size() ? cells.get(column) : "";
                int cellOffset = lineStart + cellStart(cellOffsets, column);
                TextFlow cell = inlineFlow(text, cellOffset);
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
            // 公式渲染成图片；渲染失败（LaTeX 写错）时退回显示原文，
            // 编辑器的内容不会因为一个写错的公式而消失。
            if (span.styles().contains(InlineMarkdown.Style.MATH)) {
                flow.getChildren().add(mathNode(text, baseFont.getSize()));
                continue;
            }
            TextExt node = new TextExt(text);
            boolean em = span.styles().contains(InlineMarkdown.Style.EM);
            applyFont(node, fontFor(span, baseFont, text));
            applyStyle(node, span);
            InlineFonts.applyOblique(node, em);
            // 搜索命中必须按字符切分：整段套一个样式类会把整行都染色，
            // 用户看不到“命中的是哪几个字”。
            int globalStart = globalOffset + span.start();
            for (int[] run : splitByHits(text, globalStart, searchHits)) {
                TextExt runNode;
                if (run[0] == 0 && run[1] == text.length()) {
                    runNode = node;
                } else {
                    runNode = new TextExt(text.substring(run[0], run[1]));
                    applyFont(runNode, node.getFont());
                    runNode.getStyleClass().addAll(node.getStyleClass());
                    InlineFonts.applyOblique(runNode, em);
                }
                if (run[2] == 1) {
                    runNode.getStyleClass().add("md-search-hit");
                }
                flow.getChildren().add(runNode);
            }
        }
        return flow;
    }

    /** 单个行内公式：优先画图，失败则把原文当普通文字显示。 */
    private Node mathNode(String latex, double fontSize) {
        Image image = MathRenderer.render(latex, fontSize);
        if (image == null) {
            TextExt raw = new TextExt("$" + latex + "$");
            raw.getStyleClass().addAll("md-textflow", "md-math-error");
            return raw;
        }
        ImageView view = new ImageView(image);
        view.getStyleClass().add("md-math-inline");
        view.setPreserveRatio(true);
        // 略微上提，让公式基线与正文视觉上对齐
        view.setTranslateY(-Math.max(1, fontSize * 0.12));
        return view;
    }

    /** 独占公式块 {@code $$ ... $$}。 */
    private Node mathBlock(MarkdownDocument document, MarkdownBlock block) {
        String latex = mathSource(document, block);
        Image image = MathRenderer.render(latex, bodySize * 1.15);
        if (image == null) {
            // 写错/未闭合：原样展示，方便用户直接排查源码
            Label raw = new Label("$$ " + latex + " $$");
            raw.getStyleClass().add("md-math-error");
            raw.setWrapText(true);
            return raw;
        }
        ImageView view = new ImageView(image);
        view.setPreserveRatio(true);
        view.setSmooth(true);
        StackPane holder = new StackPane(view);
        holder.setAlignment(Pos.CENTER);
        holder.getStyleClass().add("md-math-block");
        return holder;
    }

    /** 取出公式块内部的 LaTeX（剔除 {@code $$} 定界符）。 */
    private static String mathSource(MarkdownDocument document, MarkdownBlock block) {
        StringBuilder sb = new StringBuilder();
        for (int line = block.startLine(); line <= block.endLine(); line++) {
            if (line > block.startLine()) {
                sb.append('\n');
            }
            sb.append(document.line(line));
        }
        String raw = sb.toString();
        int start = raw.indexOf("$$");
        if (start >= 0) {
            raw = raw.substring(start + 2);
        }
        int end = raw.lastIndexOf("$$");
        if (end >= 0) {
            raw = raw.substring(0, end);
        }
        return raw.trim();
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
    private Font fontFor(InlineMarkdown.Span span, Font base, String text) {
        boolean strong = span.styles().contains(InlineMarkdown.Style.STRONG);
        boolean em = span.styles().contains(InlineMarkdown.Style.EM);
        boolean code = span.styles().contains(InlineMarkdown.Style.CODE);
        FontWeight weight = strong || base.getStyle().toLowerCase().contains("bold")
                ? FontWeight.BOLD : FontWeight.NORMAL;
        FontPosture posture = em ? FontPosture.ITALIC : FontPosture.REGULAR;
        String family = code ? resolveFamily("mono", null) : base.getFamily();
        // 用户设置拉丁字体时，中文会回退到 CJK 字体但丢失粗体字重；
        // 加粗（含标题）且含中文时明确换成能覆盖中文的字体，粗体才会作用在
        // 中文字形上。普通/斜体文本保持用户字体，斜体由剪切变换兜底。
        if (weight == FontWeight.BOLD) {
            family = InlineFonts.ensureCoverage(family, text, code);
        }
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

    /**
     * 把一段文本按搜索命中切成连续子段，每段是 {@code {localStart, localEnd, isHit}}。
     *
     * <p>只输出变化处的边界，所以没有命中时整段只占一个元素；
     * 命中区间超出本段的部分会被截断，跨度跨段时两侧各自着色。</p>
     */
    static List<int[]> splitByHits(String text, int globalStart, List<Range> hits) {
        int length = text.length();
        if (length == 0) {
            return List.of();
        }
        boolean[] marked = new boolean[length];
        boolean any = false;
        for (Range hit : hits) {
            int from = Math.max(hit.start, globalStart);
            int to = Math.min(hit.end, globalStart + length);
            if (to <= from) {
                continue;
            }
            for (int i = from - globalStart; i < to - globalStart; i++) {
                marked[i] = true;
                any = true;
            }
        }
        if (!any) {
            return List.of(new int[]{0, length, 0});
        }
        List<int[]> runs = new ArrayList<>();
        int runStart = 0;
        for (int i = 1; i <= length; i++) {
            if (i == length || marked[i] != marked[runStart]) {
                runs.add(new int[]{runStart, i, marked[runStart] ? 1 : 0});
                runStart = i;
            }
        }
        return runs;
    }

    /**
     * 设置文本节点的字体。
     *
     * <p>不能只调用 {@code setFont()}：JavaFX 的 CSS 优先级高于代码设置的字体，
     * 块 hover 触发样式重算时，根节点的 {@code -fx-font-size: 13px} 会把
     * {@code setFont()} 的结果覆盖掉，表现为鼠标移过行内样式时文字缩水、
     * 移开又恢复。这里同时把字体写入内联样式，内联样式优先级最高，重算后
     * 仍保持代码计算的字号、字体与粗细。</p>
     */
    private static void applyFont(TextExt node, Font font) {
        node.setFont(font);
        String style = font.getStyle() == null ? "" : font.getStyle().toLowerCase();
        String family = font.getFamily() == null ? "System" : font.getFamily().replace("\"", "");
        StringBuilder css = new StringBuilder();
        css.append("-fx-font-family: \"").append(family).append("\";");
        css.append("-fx-font-size: ").append(font.getSize()).append("px;");
        if (style.contains("bold")) {
            css.append("-fx-font-weight: bold;");
        }
        if (style.contains("italic") || style.contains("oblique")) {
            css.append("-fx-font-style: italic;");
        }
        node.setStyle(css.toString());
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
                case MATH -> node.getStyleClass().add("md-math");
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
        List<String> cells = new ArrayList<>();
        for (String[] cell : splitRowCells(line)) {
            cells.add(cell[0]);
        }
        return cells;
    }

    /**
     * 拆表格行，返回每个单元格的 {@code {text, startOffset}}。
     *
     * <p>偏移是单元格文本在<b>该行内</b>的起始位置（已跳过首尾空白），
     * 调用方再加上行首的全局偏移即可得到文档全局偏移。搜索命中靠它定位，
     * 早先固定传 0 会让表格里高亮到完全不相干的位置。</p>
     */
    static List<String[]> splitRowCells(String line) {
        List<String[]> cells = new ArrayList<>();
        int i = 0;
        int n = line.length();
        // 跳过前导空白与可选的首个 |
        while (i < n && Character.isWhitespace(line.charAt(i))) {
            i++;
        }
        if (i < n && line.charAt(i) == '|') {
            i++;
        }
        StringBuilder current = new StringBuilder();
        int cellBegin = i;
        while (i < n) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < n && line.charAt(i + 1) == '|') {
                current.append('|');
                i += 2;
            } else if (c == '|') {
                cells.add(trimmed(current, cellBegin));
                current.setLength(0);
                i++;
                cellBegin = i;
            } else {
                current.append(c);
                i++;
            }
        }
        // 末尾的 | 会产生一个空单元格，丢弃
        String tail = current.toString();
        if (!tail.isBlank() || cellBegin < n) {
            cells.add(trimmed(current, cellBegin));
        }
        if (!cells.isEmpty() && cells.get(cells.size() - 1)[0].isEmpty() && tail.isBlank()) {
            cells.remove(cells.size() - 1);
        }
        return cells;
    }

    /** 去除首尾空白，并把起始偏移推进到第一个非空白字符。 */
    private static String[] trimmed(StringBuilder raw, int startOffset) {
        String text = raw.toString();
        int lead = 0;
        while (lead < text.length() && Character.isWhitespace(text.charAt(lead))) {
            lead++;
        }
        int end = text.length();
        while (end > lead && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return new String[]{text.substring(lead, end), String.valueOf(startOffset + lead)};
    }

    /** 拆表格行，只返回每个单元格的行内起始偏移。 */
    static List<Integer> splitRowOffsets(String line) {
        List<Integer> offsets = new ArrayList<>();
        for (String[] cell : splitRowCells(line)) {
            offsets.add(Integer.parseInt(cell[1]));
        }
        return offsets;
    }

    /** 取第 column 个单元格的行内起始偏移；越界时回到行首。 */
    private static int cellStart(List<Integer> offsets, int column) {
        return column >= 0 && column < offsets.size() ? offsets.get(column) : 0;
    }
}
