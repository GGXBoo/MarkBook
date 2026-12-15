package com.ggx.markbook.editor.wysiwyg;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import jfx.incubator.scene.control.richtext.RichTextArea;
import jfx.incubator.scene.control.richtext.SelectionSegment;
import jfx.incubator.scene.control.richtext.model.StyledInput;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.RichParagraph;
import jfx.incubator.scene.control.richtext.model.RichTextModel;
import jfx.incubator.scene.control.richtext.model.SimpleViewOnlyStyledModel;
import jfx.incubator.scene.control.richtext.model.StyleAttributeMap;
import jfx.incubator.scene.control.richtext.model.StyledSegment;

import java.util.List;

/**
 * RichTextArea 27 小原型。
 *
 * <p>验证两个关键问题，决定是否值得把所见即所得整体迁移到
 * {@code jfx.incubator.scene.control.richtext.RichTextArea}：</p>
 * <ol>
 *   <li><b>隐藏标记</b>：可编辑 {@link RichTextModel} 中保留原始 Markdown 文本，
 *       只对标记（{@code **}、{@code # } 等）套"1px 透明"样式属性，
 *       正文只对可见片段套 BOLD/ITALIC/代码等样式。验证文本是否仍可无损往返。</li>
 *   <li><b>表格 Region</b>：只读 {@link SimpleViewOnlyStyledModel} 支持
 *       {@code addParagraph(Supplier<Region>)}，可以直接复用现有
 *       {@link BlockRenderer} 渲染表格；同时验证可编辑模型是否支持段落 Region。</li>
 * </ol>
 *
 * <p>运行：{@code ./gradlew runPrototype}。加 {@code -Dprototype.autoexit=2500}
 * 可以在布局完成后自动退出，便于命令行验证。</p>
 */
public class RichTextAreaPrototype extends Application {

    private static final String SAMPLE = String.join("\n",
            "# 原型标题",
            "",
            "普通文字，**加粗**、*斜体*、~~删除线~~、`行内代码`、[链接](https://example.com)。",
            "",
            "- 列表项一",
            "- 列表项二",
            "",
            "| 能力 | 可编辑 RichTextArea | 只读 RichTextArea |",
            "|------|--------------------|-------------------|",
            "| 段落 Region | ? | 支持 |",
            "| 隐藏标记 | 样式模拟 | 无需标记 |");

    private static final String SEARCH_TERM = "加粗";

    /** 标记隐藏样式：1px 字号 + 全透明文字颜色，保留字符偏移与文本内容。 */
    private static final StyleAttributeMap HIDDEN = StyleAttributeMap.builder()
            .setFontSize(1.0)
            .setTextColor(Color.TRANSPARENT)
            .build();

    private static final StyleAttributeMap BOLD = StyleAttributeMap.builder()
            .setBold(true)
            .build();

    private static final StyleAttributeMap ITALIC = StyleAttributeMap.builder()
            .setItalic(true)
            .build();

    private static final StyleAttributeMap STRIKE = StyleAttributeMap.builder()
            .setStrikeThrough(true)
            .setTextColor(Color.web("#6b7280"))
            .build();

    private static final StyleAttributeMap CODE = StyleAttributeMap.builder()
            .setFontFamily("Monospace")
            .setFontSize(13.0)
            .setTextColor(Color.web("#b33771"))
            .build();

    private static final StyleAttributeMap LINK = StyleAttributeMap.builder()
            .setTextColor(Color.web("#2f6feb"))
            .setUnderline(true)
            .build();

    private static final StyleAttributeMap HIGHLIGHT_1 = StyleAttributeMap.builder()
            .set(StyleAttributeMap.TEXT_HIGHLIGHT_1, true)
            .build();

    private RichTextArea editorArea;
    private RichTextArea viewArea;
    private RichTextModel editModel;
    private SimpleViewOnlyStyledModel viewModel;

    @Override
    public void start(Stage stage) {
        editModel = new RichTextModel();
        editorArea = new RichTextArea(editModel);
        editorArea.setLineEnding(jfx.incubator.scene.control.richtext.LineEnding.LF);
        editorArea.setWrapText(true);
        editorArea.getStyleClass().addAll("prototype-editor", "markdown-editor");
        applyPrototypeStyles(editorArea);

        buildEditableSample();

        // 只读视图：表格等块复用 BlockRenderer 渲染成 Region 段落
        viewModel = buildViewOnlyModel();
        viewArea = new RichTextArea(viewModel);
        viewArea.setEditable(false);
        viewArea.setWrapText(true);
        viewArea.getStyleClass().add("prototype-view");
        applyPrototypeStyles(viewArea);

        SplitPane split = new SplitPane(
                titled("可编辑 RichTextArea：保留 Markdown 原文 + 隐藏标记样式", editorArea),
                titled("只读 RichTextArea：表格 = Region 段落（复用 BlockRenderer）", viewArea));
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.42);
        // wysiwyg.css 的调色板变量（-md-surface 等）定义在 .md-root 上；
        // 样式表挂在 split 上，祖先节点的 .md-root 规则才会把变量带给 Region 段落
        split.getStyleClass().add("md-root");
        split.getStylesheets().add(ClassLoader.getSystemResource("css/wysiwyg.css").toExternalForm());

        Scene scene = new Scene(split, 1000, 760);
        stage.setTitle("RichTextArea 原型");
        stage.setScene(scene);
        stage.show();

        Platform.runLater(() -> {
            split.applyCss();
            split.layout();
            report(scene);
            String autoExit = System.getProperty("prototype.autoexit");
            if (autoExit == null) {
                autoExit = System.getenv("PROTOTYPE_AUTOEXIT");
            }
            if (autoExit != null) {
                long delay = Long.parseLong(autoExit);
                new Thread(() -> {
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException ignored) {
                    }
                    Platform.exit();
                }).start();
            }
        });
    }

    private static VBox titled(String title, Node content) {
        Label label = new Label(title);
        label.setStyle("-fx-font-weight: bold; -fx-padding: 4 8; -fx-background-color: #f6f8fa;");
        label.setMaxWidth(Double.MAX_VALUE);
        VBox box = new VBox(label, content);
        VBox.setVgrow(content, javafx.scene.layout.Priority.ALWAYS);
        return box;
    }

    private static void applyPrototypeStyles(RichTextArea area) {
        String wysiwyg = RichTextAreaPrototype.class.getClassLoader()
                .getResource("css/wysiwyg.css").toExternalForm();
        String proto = RichTextAreaPrototype.class.getClassLoader()
                .getResource("css/richtext-prototype.css").toExternalForm();
        area.getStylesheets().addAll(wysiwyg, proto);
    }

    // ---- 1. 可编辑模型：原文 + 样式模拟隐藏标记 ----

    private void buildEditableSample() {
        editorArea.replaceText(TextPos.ZERO, TextPos.ZERO, SAMPLE);
        MarkdownDocument doc = MarkdownDocument.of(SAMPLE);

        for (MarkdownBlock block : doc.blocks()) {
            applyBlockParagraphAttrs(block);
        }
        for (int line = 0; line < editModel.size(); line++) {
            String text = editModel.getPlainText(line);
            styleInlineSpans(line, text);
            applyBlockCharAttrs(line, text, doc);
        }
        // 先套块级字符样式（标题字号/加粗），再套行内样式，最后隐藏标记，
        // 否则全行标题字号会把标记重新撑大
        applySearchHighlight();
        // 搜索高亮覆盖在可见文本上即可
        editorArea.select(TextPos.ofLeading(0, 0));
    }

    private void applyBlockParagraphAttrs(MarkdownBlock block) {
        if (block.type().isHeading() && block.headingLevel() <= 6) {
            double size = switch (block.headingLevel()) {
                case 1 -> 26.0;
                case 2 -> 21.0;
                case 3 -> 18.0;
                default -> 15.0;
            };
            StyleAttributeMap attrs = StyleAttributeMap.builder()
                    .setFontSize(size)
                    .setSpaceAbove(10.0)
                    .setSpaceBelow(4.0)
                    .build();
            applyParagraphOnly(block.startLine(), block.endLine(), attrs);
        } else if (block.type().isList()) {
            String bullet = block.type() == MarkdownBlock.Type.ORDERED_ITEM ? block.marker() : "\u2022";
            StyleAttributeMap attrs = StyleAttributeMap.builder()
                    .setBullet(bullet)
                    .setSpaceLeft(20.0)
                    .build();
            applyParagraphOnly(block.startLine(), block.endLine(), attrs);
        } else if (block.type() == MarkdownBlock.Type.TABLE) {
            StyleAttributeMap attrs = StyleAttributeMap.builder()
                    .setFontFamily("Monospace")
                    .setFontSize(12.0)
                    .setBackground(Color.web("#f6f8fa"))
                    .setSpaceAbove(6.0)
                    .setSpaceBelow(6.0)
                    .build();
            applyParagraphOnly(block.startLine(), block.endLine(), attrs);
        }
    }

    private void applyParagraphOnly(int startLine, int endLine, StyleAttributeMap attrs) {
        int endOffset = editModel.getParagraphLength(endLine);
        editModel.applyStyle(TextPos.ofLeading(startLine, 0),
                TextPos.ofLeading(endLine, endOffset), attrs, false);
    }

    private void applyBlockCharAttrs(int line, String text, MarkdownDocument doc) {
        // 每行找到所属块：简单按行号匹配（原型范围内足够）
        MarkdownBlock block = blockAtLine(doc, line);
        if (block == null) {
            return;
        }
        if (block.type().isHeading()) {
            int prefix = BlockRenderer.prefixLength(text);
            int contentStart = Math.min(prefix, text.length());
            if (contentStart > 0) {
                applySpan(line, 0, contentStart, HIDDEN);
            }
            if (text.length() > contentStart) {
                double size = switch (block.headingLevel()) {
                    case 1 -> 26.0;
                    case 2 -> 21.0;
                    case 3 -> 18.0;
                    default -> 15.0;
                };
                applySpan(line, contentStart, text.length(),
                        StyleAttributeMap.builder().setBold(true).setFontSize(size).build());
            }
        } else if (block.type().isList()) {
            int offset = BlockRenderer.contentOffset(text);
            if (offset > 0) {
                applySpan(line, 0, Math.min(offset, text.length()), HIDDEN);
            }
        } else if (block.type() == MarkdownBlock.Type.TABLE) {
            applySpan(line, 0, text.length(), StyleAttributeMap.builder()
                    .setFontFamily("Monospace")
                    .setFontSize(12.0)
                    .build());
        }
    }

    private static MarkdownBlock blockAtLine(MarkdownDocument doc, int line) {
        for (MarkdownBlock block : doc.blocks()) {
            if (line >= block.startLine() && line <= block.endLine()) {
                return block;
            }
        }
        return null;
    }

    private void styleInlineSpans(int line, String text) {
        for (InlineMarkdown.Span span : InlineMarkdown.parse(text)) {
            if (span.end() <= span.start()) {
                continue;
            }
            if (span.marker()) {
                applySpan(line, span.start(), span.end(), HIDDEN);
                continue;
            }
            for (InlineMarkdown.Style style : span.styles()) {
                switch (style) {
                    case STRONG -> applySpan(line, span.start(), span.end(), BOLD);
                    case EM -> applySpan(line, span.start(), span.end(), ITALIC);
                    case DEL -> applySpan(line, span.start(), span.end(), STRIKE);
                    case CODE -> applySpan(line, span.start(), span.end(), CODE);
                    case LINK, IMAGE -> applySpan(line, span.start(), span.end(), LINK);
                    default -> {
                    }
                }
            }
        }
    }

    private void applySpan(int line, int from, int to, StyleAttributeMap attrs) {
        if (to <= from) {
            return;
        }
        int length = editModel.getParagraphLength(line);
        int safeTo = Math.min(to, length);
        if (safeTo <= from) {
            return;
        }
        // 关键：第 4 个参数是 merge。字符属性必须 merge=true，
        // 否则 RichTextModel 会把该行段落属性（标题字号、列表 bullet）一起置空。
        editModel.applyStyle(TextPos.ofLeading(line, from), TextPos.ofLeading(line, safeTo), attrs, true);
    }

    private void applySearchHighlight() {
        for (int line = 0; line < editModel.size(); line++) {
            String text = editModel.getPlainText(line);
            int index = text.indexOf(SEARCH_TERM);
            if (index >= 0) {
                applySpan(line, index, index + SEARCH_TERM.length(), HIGHLIGHT_1);
            }
        }
    }

    // ---- 2. 只读模型：表格用 Region 段落 ----

    private SimpleViewOnlyStyledModel buildViewOnlyModel() {
        SimpleViewOnlyStyledModel model = new SimpleViewOnlyStyledModel();
        MarkdownDocument doc = MarkdownDocument.of(SAMPLE);
        BlockRenderer renderer = new BlockRenderer(null, null, List.of(), 15, null);

        for (MarkdownBlock block : doc.blocks()) {
            if (block.type() == MarkdownBlock.Type.TABLE) {
                // 核心验证：Region 段落直接复用 BlockRenderer 的表格节点
                model.addParagraph(() -> {
                    Node table = renderer.render(doc, block);
                    StackPane holder = new StackPane(table);
                    holder.setAlignment(Pos.TOP_LEFT);
                    return holder;
                });
                model.nl();
                continue;
            }
            if (block.type() == MarkdownBlock.Type.BLANK) {
                model.setParagraphAttributes(StyleAttributeMap.builder().setFontSize(8.0).build());
                model.nl();
                continue;
            }
            String source = doc.blockSource(block);
            // 只读视图直接按块源码分词并套字符样式（表格已走 Region）
            boolean heading = block.type().isHeading();
            double headingSize = heading ? switch (block.headingLevel()) {
                case 1 -> 26.0;
                case 2 -> 21.0;
                case 3 -> 18.0;
                default -> 15.0;
            } : 13.0;
            if (block.type().isList()) {
                model.setParagraphAttributes(StyleAttributeMap.builder()
                        .setBullet("\u2022")
                        .setSpaceLeft(20.0)
                        .build());
            }
            boolean any = false;
            int paragraphOffset = 0;
            for (InlineMarkdown.Span span : InlineMarkdown.parse(source)) {
                if (span.marker() || span.end() <= span.start()) {
                    continue;
                }
                String text = span.text(source);
                StyleAttributeMap.Builder builder = StyleAttributeMap.builder();
                if (heading) {
                    builder.setBold(true).setFontSize(headingSize);
                }
                for (InlineMarkdown.Style style : span.styles()) {
                    switch (style) {
                        case STRONG -> builder.setBold(true);
                        case EM -> builder.setItalic(true);
                        case DEL -> builder.setStrikeThrough(true);
                        case CODE -> builder.setFontFamily("Monospace").setTextColor(Color.web("#b33771"));
                        case LINK, IMAGE -> builder.setTextColor(Color.web("#2f6feb")).setUnderline(true);
                        default -> {
                        }
                    }
                }
                model.addSegment(text, builder.build());
                int hit = text.indexOf(SEARCH_TERM);
                if (hit >= 0) {
                    // highlight 的偏移是段落内偏移，要加上前面已添加文本的长度
                    int from = paragraphOffset + hit;
                    model.highlight(from, from + SEARCH_TERM.length(), "hit");
                }
                paragraphOffset += text.length();
                any = true;
            }
            if (!any) {
                model.addSegment("");
            }
            model.nl();
        }
        return model;
    }

    // ---- 诊断输出 ----

    private void report(Scene scene) {
        // 可编辑模型文本往返
        StringBuilder reconstructed = new StringBuilder();
        for (int i = 0; i < editModel.size(); i++) {
            if (i > 0) {
                reconstructed.append('\n');
            }
            reconstructed.append(editModel.getPlainText(i));
        }
        boolean roundTrip = reconstructed.toString().equals(SAMPLE);

        int hiddenRuns = 0;
        for (int line = 0; line < editModel.size(); line++) {
            RichParagraph paragraph = editModel.getParagraph(line);
            for (int i = 0; i < paragraph.getSegmentCount(); i++) {
                StyledSegment segment = paragraph.getSegment(i);
                StyleAttributeMap attrs = segment.getStyleAttributeMap(null);
                if (attrs != null && attrs.contains(StyleAttributeMap.FONT_SIZE)
                        && attrs.getFontSize() != null && attrs.getFontSize() <= 1.0) {
                    hiddenRuns++;
                }
            }
        }

        int regions = 0;
        for (int i = 0; i < viewModel.size(); i++) {
            if (viewModel.getParagraph(i).getParagraphRegion() != null) {
                regions++;
            }
        }
        int tableNodes = viewArea.lookupAll(".md-table").size();
        int viewHits = viewArea.lookupAll(".hit").size();
        int editHits = editorArea.lookupAll(".text-highlight-1").size();

        // 可编辑模型是否支持 Region 段落
        String regionSupport = "支持";
        try {
            StyledInput regionInput = new StyledInput() {
                private int index;
                private final List<StyledSegment> segments = List.of(
                        StyledSegment.of("region-test"),
                        StyledSegment.ofRegion(() -> new Label("region")));

                @Override
                public StyledSegment nextSegment() {
                    return index < segments.size() ? segments.get(index++) : null;
                }

                @Override
                public void close() {
                }
            };
            editorArea.replaceText(editorArea.getDocumentEnd(), editorArea.getDocumentEnd(), regionInput);
            regionSupport = "支持";
        } catch (UnsupportedOperationException ex) {
            regionSupport = "不支持（" + ex.getClass().getSimpleName() + "）";
        }

        // 隐藏标记后的光标移动：偏移仍然经过标记字符
        editorArea.select(TextPos.ofLeading(0, 0));
        StringBuilder caretPath = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            editorArea.moveRight();
            TextPos pos = editorArea.getCaretPosition();
            if (caretPath.length() > 0) {
                caretPath.append(',');
            }
            caretPath.append(pos.index()).append(':').append(pos.offset());
        }

        // 复制选区时是否会把隐藏标记一并带出
        String copied = copyLineThree();

        // 标题字号 / 列表项目符号是否真的渲染出来
        int headingTexts = 0;
        int bulletTexts = 0;
        int visibleTextNodes = 0;
        StringBuilder renderedText = new StringBuilder();
        for (Node node : editorArea.lookupAll("*")) {
            if (node instanceof javafx.scene.text.Text text) {
                visibleTextNodes++;
                renderedText.append(text.getText());
                if (text.getFont().getSize() >= 20) {
                    headingTexts++;
                }
                if ("\u2022".equals(text.getText()) || text.getText().contains("\u2022")) {
                    bulletTexts++;
                }
            }
        }
        // 选区文本（选中第 3 行中"加粗"两个可见字符）
        String line2 = editModel.getPlainText(2);
        int boldStart = line2.indexOf(SEARCH_TERM);
        editorArea.select(TextPos.ofLeading(2, boldStart), TextPos.ofLeading(2, boldStart + SEARCH_TERM.length()));
        String selected = selectionText();

        // 恢复可编辑模型到干净样本，避免把 region 测试文本留在界面上
        // （该次探测说明可编辑模型不支持 Region 后再重新加载）
        editModel = new RichTextModel();
        editorArea.setModel(editModel);
        buildEditableSample();

        System.out.println("[prototype] editable paragraphs=" + editModel.size()
                + " roundTrip=" + roundTrip + " hiddenRuns=" + hiddenRuns
                + " highlightShapes=" + editHits);
        System.out.println("[prototype] view paragraphs=" + viewModel.size()
                + " regionParagraphs=" + regions + " tableNodesInScene=" + tableNodes
                + " viewHighlightShapes=" + viewHits);
        System.out.println("[prototype] editable model insertParagraph: " + regionSupport);
        System.out.println("[prototype] caret over hidden markers (" + caretPath + ")");
        System.out.println("[prototype] headingTexts=" + headingTexts + " bulletTexts=" + bulletTexts
                + " visibleTextNodes=" + visibleTextNodes
                + " selectedVisibleText=[" + selected + "]"
                + " copySelection=[" + copied + "]");
        System.out.println("[prototype] rendered editable text=[" + renderedText + "]");
        System.out.println("[prototype] line4Attrs=" + editModel.getParagraph(4).getParagraphAttributes()
                + " line0Attrs=" + editModel.getParagraph(0).getParagraphAttributes());
    }

    /** 选中第 3 行"加粗"及其前一个隐藏标记，模拟用户拖选复制。 */
    private String copyLineThree() {
        String line = editModel.getPlainText(2);
        int boldStart = line.indexOf(SEARCH_TERM);
        int from = Math.max(0, boldStart - 2);
        editorArea.select(TextPos.ofLeading(2, from), TextPos.ofLeading(2, boldStart + SEARCH_TERM.length()));
        editorArea.copy();
        String text = javafx.scene.input.Clipboard.getSystemClipboard().getString();
        return text == null ? "" : text;
    }

    private String selectionText() {
        SelectionSegment sel = editorArea.getSelection();
        if (sel == null || sel.isCollapsed()) {
            return "";
        }
        TextPos min = sel.getMin();
        TextPos max = sel.getMax();
        String paragraph = editorArea.getModel().getPlainText(min.index());
        int from = Math.max(0, Math.min(min.offset(), paragraph.length()));
        int to = Math.max(from, Math.min(max.offset(), paragraph.length()));
        if (min.index() != max.index()) {
            return paragraph.substring(from);
        }
        return paragraph.substring(from, to);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
