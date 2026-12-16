package com.ggx.markbook.editor.wysiwyg;

import com.ggx.markbook.keyword.MarkdownSourceDecorator;
import com.ggx.markbook.options.Options;
import com.ggx.markbook.utils.Range;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.util.Duration;
import jfx.incubator.scene.control.richtext.CodeArea;
import jfx.incubator.scene.control.richtext.LineEnding;
import jfx.incubator.scene.control.richtext.SelectionSegment;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.ContentChange;
import jfx.incubator.scene.control.richtext.model.StyledTextModel;
import org.fxmisc.richtext.StyleClassedTextArea;
import org.fxmisc.richtext.model.StyleSpansBuilder;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 块级所见即所得编辑器：不依赖 WebView，直接用 JavaFX 控件渲染 Markdown。
 *
 * <p>工作方式：文档被切成 {@link MarkdownBlock} 列表，每块渲染成静态视图；
 * 点击某块时只把该块换成"就地编辑"控件（显示淡化标记 + 内联样式），
 * 失焦或切到别的块时再折回静态视图。切换块只重绘两个块，不整篇重建。</p>
 *
 * <p>块列表由 {@link BlockListView} 按视口虚拟化：只创建视口附近的块节点，
 * 其余块按估算高度占位，因此打开几 MB 的文档也不会一次性创建全部节点。</p>
 *
 * <p>块渲染只读取源码、绝不改写文本，因此内存里的文本始终是用户的原始
 * Markdown，保存与导出都不会丢信息。</p>
 */
public class WysiwygEditorPane {

    /** 大纲条目。 */
    public record Heading(int line, int level, String text) {
    }

    /** 正文最大宽度，超出后居中留白，接近写作稿纸的观感。 */
    private static final double MAX_CONTENT_WIDTH = 880;

    private final StackPane root = new StackPane();
    private final ScrollPane scrollPane = new ScrollPane();
    private final VBox contentRoot = new VBox();
    /** 按视口虚拟化的块列表：只渲染视口附近的块，大文档也能快速打开。 */
    private final BlockListView blockList = new BlockListView();
    /** 文档末尾下方的空白区：点一下就接着写，这是最常用的追加入口。 */
    private final Region tailArea = new Region();
    private final CodeArea sourceArea = new CodeArea();
    private final MarkdownSourceDecorator sourceDecorator = new MarkdownSourceDecorator();

    private final ReadOnlyStringWrapper markDownText = new ReadOnlyStringWrapper("");
    private final ReadOnlyStringWrapper title = new ReadOnlyStringWrapper("");
    private final StringProperty coordinate = new SimpleStringProperty("1:1");
    private final ObservableList<Heading> headings = FXCollections.observableArrayList();

    private MarkdownDocument document = MarkdownDocument.empty();
    private final TextHistory history = new TextHistory();
    private BlockRenderer blockRenderer;
    private Path baseDir;
    private boolean sourceMode;
    /** 源码区内容是否落后于 document。只在进入源码模式时才同步，避免打开大文件时解析整篇高亮。 */
    private boolean sourceStale = true;
    /** 源码模式编辑防抖：停顿后才重建 MarkdownDocument 与高亮，避免每次按键全量解析。 */
    private final PauseTransition sourcePause = new PauseTransition(Duration.millis(250));
    private boolean sourceDirty;
    private boolean editable = true;
    private boolean suppress;
    private BlockEditor activeEditor;
    /** 当前编辑控件是否真的改动过文本；未改动时提交无需整篇重绘。 */
    private boolean dirtyInEditor;
    private List<Range> searchHits = List.of();
    /** 标题原文 → 去掉行内标记后的可见文本；避免每次输入都重新解析所有标题。 */
    private final java.util.Map<String, String> headingTextCache =
            new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, String> eldest) {
                    return size() > 4096;
                }
            };

    private double lastPressSceneX;
    private double lastPressSceneY;
    /** 挂在 Scene 上的撤销/重做快捷键过滤器：焦点不在编辑控件时也要生效。 */
    private final EventHandler<KeyEvent> shortcutFilter = this::handleShortcut;

    public WysiwygEditorPane() {
        blockRenderer = new BlockRenderer(null, this::onBlockActivated, searchHits);

        contentRoot.getStyleClass().add("md-document-root");
        contentRoot.setAlignment(Pos.TOP_CENTER);

        tailArea.getStyleClass().add("md-tail");
        tailArea.setPickOnBounds(true);
        tailArea.setMinHeight(120);
        VBox.setVgrow(tailArea, Priority.ALWAYS);
        tailArea.setOnMousePressed(event -> {
            appendNewBlockAtEnd();
            event.consume();
        });

        contentRoot.getChildren().addAll(blockList, tailArea);

        scrollPane.setContent(contentRoot);
        scrollPane.setFitToWidth(true);
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scrollPane.getStyleClass().add("md-scroll");
        scrollPane.viewportBoundsProperty().addListener((obs, oldValue, value) -> {
            double available = Math.max(320, value.getWidth());
            blockList.setPrefWidth(Math.min(MAX_CONTENT_WIDTH, available));
            blockList.setMaxWidth(Math.min(MAX_CONTENT_WIDTH, available));
            // 让文档区至少占满一屏，末尾的空白才是可点击的追加区
            contentRoot.setMinHeight(value.getHeight());
            blockList.refreshVisible();
        });
        scrollPane.vvalueProperty().addListener((obs, oldValue, value) -> blockList.refreshVisible());
        blockList.setScrollPane(scrollPane);

        // 源码模式：OpenJFX 孵化模块的 CodeArea，高亮由 SyntaxDecorator 按段落提供
        sourceArea.setLineEnding(LineEnding.LF);
        sourceArea.setSyntaxDecorator(sourceDecorator);
        sourceArea.getStyleClass().addAll("md-source", "markdown-editor");
        sourceArea.getStylesheets().addAll("css/MarkdownEditor.css", "css/prism.css");
        sourceArea.setWrapText(true);
        sourceArea.setFont(sourceFont());
        sourceArea.setVisible(false);
        sourceArea.setManaged(false);
        sourceArea.getModel().addListener(this::onSourceContentChange);
        sourceArea.caretPositionProperty().addListener((obs, oldValue, value) -> {
            if (value != null) {
                updateSourceCoordinate(value);
            }
        });
        sourceDecorator.setOnStylesReady(this::refreshSourceStyles);
        sourcePause.setOnFinished(event -> applyPendingSourceEdit());

        // 撤销/重做快捷键挂在 Scene 上：块编辑提交、撤销恢复都会重建节点，
        // 焦点可能落到编辑器之外的控件（侧边栏按钮等），挂在编辑器根节点上
        // 的过滤器收不到后续按键，表现为只能撤销一次、之后再按 Ctrl+Z 无效。
        root.setFocusTraversable(true);
        root.sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (oldScene != null) {
                oldScene.removeEventFilter(KeyEvent.KEY_PRESSED, shortcutFilter);
            }
            if (newScene != null) {
                newScene.addEventFilter(KeyEvent.KEY_PRESSED, shortcutFilter);
            }
        });

        // 记录按下位置：切换块后据此把光标落到用户实际点击的位置
        root.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            lastPressSceneX = event.getSceneX();
            lastPressSceneY = event.getSceneY();
            if (activeEditor != null && (event.getTarget() == scrollPane
                    || event.getTarget() == contentRoot)) {
                commitEditing();
            }
        });

        root.getChildren().addAll(scrollPane, sourceArea);
        root.getStyleClass().add("md-root");
        // 编辑器自带样式表：不依赖宿主场景是否挂了 wysiwyg.css
        root.getStylesheets().add("css/wysiwyg.css");

        // 设置里改字号/字体后即时重绘（编辑器自行监听，外部无需关心）
        Options.fontSizeProperty().addListener((obs, oldValue, value) -> applyFontSettings());
        Options.fontFamilyProperty().addListener((obs, oldValue, value) -> applyFontSettings());

        renderAll();
    }

    private void handleShortcut(KeyEvent event) {
        if (!event.isShortcutDown()) {
            return;
        }
        KeyCode code = event.getCode();
        if (code != KeyCode.Z && code != KeyCode.Y) {
            return;
        }
        Scene scene = root.getScene();
        if (scene != null) {
            Node focus = scene.getFocusOwner();
            if (focus instanceof javafx.scene.control.TextInputControl
                    && !(focus instanceof StyleClassedTextArea)) {
                // 查找框、设置里的输入框等自己处理快捷键
                return;
            }
        }
        if (code == KeyCode.Z) {
            if (event.isShiftDown()) {
                redo();
            } else {
                undo();
            }
        } else {
            redo();
        }
        event.consume();
    }

    // ---- 对外接口 ----

    public Node getNode() {
        return root;
    }

    public ReadOnlyStringWrapper markDownTextProperty() {
        return markDownText;
    }

    public MarkdownDocument getDocument() {
        flushSourceEdits();
        return document;
    }

    public String getMarkDownText() {
        flushSourceEdits();
        return document.text();
    }

    /** 当前选区文本（源码模式或块编辑态），无选区返回空串。 */
    public String getSelectedText() {
        if (sourceMode) {
            return selectedSourceText();
        }
        return activeEditor == null ? "" : activeEditor.area.getSelectedText();
    }

    public ReadOnlyStringWrapper titleProperty() {
        return title;
    }

    public ReadOnlyStringProperty coordinateProperty() {
        return coordinate;
    }

    public ObservableList<Heading> headings() {
        return headings;
    }

    public CodeArea getSourceArea() {
        return sourceArea;
    }

    public boolean isEditingBlock() {
        return activeEditor != null;
    }

    public boolean isSourceMode() {
        return sourceMode;
    }

    public boolean isEditable() {
        return editable;
    }

    public void setBaseDir(Path baseDir) {
        this.baseDir = baseDir;
        rebuildRenderer();
        blockList.setRenderer(blockRenderer);
        blockList.replaceRenderer(blockRenderer);
    }

    /**
     * 阅读模式：沿用同一套块渲染视图，只禁用点击进入编辑。
     * 不再另建只读模型，打开/切换都没有额外重建成本。
     */
    public void setEditable(boolean editable) {
        if (this.editable == editable) {
            return;
        }
        if (!editable) {
            commitEditing();
        }
        this.editable = editable;
        rebuildRenderer();
        updateModeVisibility();
        blockList.replaceRenderer(blockRenderer);
    }

    /** 在"所见即所得"与"带语法高亮的源码"之间切换。 */
    public void setSourceMode(boolean sourceMode) {
        if (this.sourceMode == sourceMode) {
            return;
        }
        if (sourceMode) {
            commitEditing();
        } else {
            // flushSourceEdits 后 document 已经与源码区一致，无需再次解析全文
            flushSourceEdits();
        }
        this.sourceMode = sourceMode;
        updateModeVisibility();
        if (sourceMode) {
            if (sourceStale) {
                refreshSourceFromDocument();
            }
            sourceArea.select(TextPos.ZERO);
            sourceArea.clearUndoRedo();
            sourceArea.requestFocus();
        } else {
            sourceStale = false;
            history.clear();
        }
        if (sourceMode) {
            updateHeadings();
        } else {
            renderAll();
        }
    }

    /** 把当前文档同步到源码区（仅进入源码模式或源码区可见时调用）。 */
    private void refreshSourceFromDocument() {
        boolean oldSuppress = suppress;
        suppress = true;
        try {
            sourcePause.stop();
            sourceDirty = false;
            String text = document.text();
            // 先清掉旧样式再替换文本，替换完成后再提交新文本触发高亮计算：
            // CodeArea.setText 会回调装饰器 handleChange，顺序反了会把刚算好的结果作废。
            sourceDecorator.reset();
            sourceArea.setText(text);
            sourceArea.clearUndoRedo();
            sourceDecorator.setText(text);
        } finally {
            suppress = oldSuppress;
        }
        sourceStale = false;
        refreshSourceStyles();
    }

    /** 源码模式编辑停顿后的处理：重建文档（含标题/大纲）并后台重算高亮。 */
    private void applyPendingSourceEdit() {
        if (!sourceDirty || !sourceMode) {
            return;
        }
        sourceDirty = false;
        String text = sourceArea.getText();
        document = MarkdownDocument.of(text);
        markDownText.set(text);
        sourceDecorator.setText(text);
        updateHeadings();
        TextPos caret = sourceArea.getCaretPosition();
        if (caret != null) {
            updateCoordinate(sourceOffset(caret));
        }
    }

    /** 立即提交源码模式下尚未落盘到 document 的编辑（保存/导出/查找/切回前调用）。 */
    public void flushSourceEdits() {
        if (sourceDirty && Platform.isFxApplicationThread()) {
            sourcePause.stop();
            applyPendingSourceEdit();
        }
    }

    private void updateModeVisibility() {
        boolean normal = !sourceMode;
        scrollPane.setVisible(normal);
        scrollPane.setManaged(normal);
        sourceArea.setVisible(sourceMode);
        sourceArea.setManaged(sourceMode);
    }

    public void setNewFileContent(String text) {
        activeEditor = null;
        document = MarkdownDocument.of(text);
        history.clear();
        sourceStale = true;
        sourcePause.stop();
        sourceDirty = false;
        sourceDecorator.reset();
        // 源码区不可见时不在打开文件时灌入整篇文本：
        // CodeArea.setText + 全量语法解析对 5MB 文档要好几秒到十几秒，
        // 等用户真正切到源码模式时再按需同步。
        if (sourceMode) {
            refreshSourceFromDocument();
        }
        markDownText.set(document.text());
        renderAll();
        updateHeadings();
        updateCoordinate(0);
        scrollPane.setVvalue(0);
        blockList.refreshVisible();
    }

    public void saveFile(File file) {
        flushSourceEdits();
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(file, false))) {
            writer.write(document.text());
            writer.flush();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public void jumpToLine(int line) {
        flushSourceEdits();
        int offset = document.lineStart(Math.max(0, Math.min(line, document.lineCount() - 1)));
        if (sourceMode) {
            sourceArea.select(sourceTextPos(offset));
            return;
        }
        if (editable) {
            activateBlockAtOffset(offset, false);
        }
        scrollToOffset(offset);
    }

    /** 当前插入点（全局偏移），无焦点时返回 0。 */
    public int caretOffset() {
        if (sourceMode) {
            TextPos caret = sourceArea.getCaretPosition();
            if (caret == null) {
                return 0;
            }
            if (sourceDirty) {
                // 尚未落盘时用 charIndex（整篇字符偏移）兜底
                return Math.max(0, caret.charIndex());
            }
            return sourceOffset(caret);
        }
        return activeEditor == null ? 0 : activeEditor.startOffset + activeEditor.area.getCaretPosition();
    }

    // ---- 剪贴板 ----

    public void cut() {
        if (sourceMode) {
            sourceArea.cut();
            return;
        }
        activeBlockArea().ifPresent(StyleClassedTextArea::cut);
    }

    public void copy() {
        if (sourceMode) {
            sourceArea.copy();
            return;
        }
        activeBlockArea().ifPresent(StyleClassedTextArea::copy);
    }

    public void paste() {
        if (sourceMode) {
            sourceArea.paste();
            return;
        }
        activeBlockArea().ifPresent(StyleClassedTextArea::paste);
    }

    private Optional<StyleClassedTextArea> activeBlockArea() {
        return activeEditor == null ? Optional.empty() : Optional.of(activeEditor.area);
    }

    // ---- 查找替换 ----

    public void setSearchHits(List<Range> hits) {
        this.searchHits = hits == null ? List.of() : hits;
        sourceDecorator.setSearchHits(this.searchHits);
        if (sourceMode) {
            refreshSourceStyles();
        } else {
            rebuildRenderer();
            // 只重建可见块节点，不重新估算整篇文档高度，搜索时不卡顿
            blockList.replaceRenderer(blockRenderer);
        }
    }

    private void refreshSourceStyles() {
        if (!sourceMode || sourceStale) {
            return;
        }
        StyledTextModel model = sourceArea.getModel();
        if (model != null) {
            model.fireStyleChangeEvent(TextPos.ZERO, model.getDocumentEnd());
        }
        // 样式变化不会改变文本，光标坐标保持不变
        TextPos caret = sourceArea.getCaretPosition();
        if (caret != null) {
            updateSourceCoordinate(caret);
        }
    }

    public void clearSearchHits() {
        setSearchHits(List.of());
    }

    public void focusHit(Range hit) {
        if (hit == null) {
            return;
        }
        flushSourceEdits();
        if (sourceMode) {
            sourceArea.select(sourceTextPos(hit.start), sourceTextPos(hit.end));
            return;
        }
        scrollToOffset(hit.start);
    }

    /** 把当前命中全部替换，作为一次可撤销的编辑。 */
    public void replaceAll(String replacement) {
        flushSourceEdits();
        List<Range> hits = searchHits;
        if (hits.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder(document.text());
        for (int i = hits.size() - 1; i >= 0; i--) {
            Range hit = hits.get(i);
            sb.replace(hit.start, hit.end, replacement);
        }
        history.record(document.text());
        activeEditor = null;
        document = MarkdownDocument.of(sb.toString());
        markDownText.set(document.text());
        sourceStale = true;
        if (sourceMode) {
            refreshSourceFromDocument();
            sourceArea.select(TextPos.ZERO);
        } else {
            renderAll();
        }
        updateHeadings();
    }

    // ---- 撤销 / 重做 ----

    public void undo() {
        if (sourceMode) {
            if (sourceArea.isUndoable()) {
                sourceArea.undo();
            }
            return;
        }
        history.undo(document.text()).ifPresent(this::restore);
    }

    public void redo() {
        if (sourceMode) {
            if (sourceArea.isRedoable()) {
                sourceArea.redo();
            }
            return;
        }
        history.redo(document.text()).ifPresent(this::restore);
    }

    private void restore(String text) {
        activeEditor = null;
        document = MarkdownDocument.of(text);
        markDownText.set(text);
        sourceStale = true;
        renderAll();
        updateHeadings();
        // 恢复时整篇重建会移除当前焦点节点；抢回焦点，避免落到侧边栏按钮上
        root.requestFocus();
    }

    // ---- 渲染 ----

    private void rebuildRenderer() {
        blockRenderer = new BlockRenderer(baseDir, editable ? this::onBlockActivated : null, searchHits,
                Options.getFontSize(), Options.getFontFamily());
    }

    private Node renderStatic(MarkdownBlock block) {
        return blockRenderer.render(document, block);
    }

    private void renderAll() {
        activeEditor = null;
        dirtyInEditor = false;
        blockList.setContent(document, blockRenderer);
        Platform.runLater(blockList::refreshVisible);
    }

    /** 块被点击：只替换新旧两个块的视图，避免整篇重建。 */
    private void onBlockActivated(MarkdownBlock block) {
        // 不能用 document.blockIndex(block) 按对象身份查找：每次编辑都会重新解析
        // 生成全新的 MarkdownBlock 实例，旧视图闭包里拿着的对象必然查不到，
        // 表现为“编辑过一处之后其他块都点不开”。这里按行号定位。
        int index = document.blockIndexAtOffset(document.lineStart(block.startLine()));
        if (index < 0) {
            return;
        }
        if (activeEditor != null && activeEditor.index == index) {
            activeEditor.area.requestFocus();
            return;
        }
        commitEditing();
        openEditor(index, false, true);
    }

    private void activateBlockAtOffset(int offset, boolean caretToEnd) {
        commitEditing();
        int index = document.blockIndexAtOffset(Math.max(0, Math.min(offset, document.text().length())));
        openEditor(index, caretToEnd, false);
    }

    /**
     * 点击文档末尾的空白处：直接进入末尾块的编辑态，必要时先补一个空行。
     */
    private void appendNewBlockAtEnd() {
        if (!editable || sourceMode) {
            return;
        }
        commitEditing();
        List<MarkdownBlock> blocks = document.blocks();
        if (blocks.isEmpty()) {
            return;
        }
        MarkdownBlock last = blocks.get(blocks.size() - 1);
        int lastIndex = blocks.size() - 1;
        if (last.type() == MarkdownBlock.Type.BLANK) {
            openEditor(lastIndex, true, false);
            return;
        }
        history.record(document.text());
        String text = document.text();
        document = document.insert(text.length(), text.endsWith("\n") ? "\n" : "\n\n");
        markDownText.set(document.text());
        sourceStale = true;
        renderAll();
        updateHeadings();
        openEditor(document.blocks().size() - 1, true, false);
    }

    /**
     * 收起当前编辑控件。
     *
     * <p>这里必须整篇重绘：编辑会替换 {@link MarkdownDocument}，其余块的视图
     * 仍持有旧文档的 {@link MarkdownBlock} 实例。只替换被编辑的那一块会让
     * 其他块继续引用过期对象，后续点击就定位不到自己的块了。</p>
     */
    private void commitEditing() {
        BlockEditor editor = activeEditor;
        if (editor == null) {
            return;
        }
        activeEditor = null;
        boolean changed = dirtyInEditor;
        dirtyInEditor = false;
        if (changed) {
            // 文本变了：行号可能整体偏移，全部视图都需要重建
            renderAll();
            updateHeadings();
            root.requestFocus();
            return;
        }
        // 只是点开看过、没有改动：仅把这一块还原成静态视图，避免整篇重排
        List<MarkdownBlock> blocks = document.blocks();
        int index = editor.index;
        if (index >= 0 && index < blocks.size()) {
            blockList.restoreNode(index, renderStatic(blocks.get(index)));
        } else {
            renderAll();
        }
        updateHeadings();
    }

    private void openEditor(int index, boolean caretToEnd, boolean fromClick) {
        if (!editable) {
            return;
        }
        List<MarkdownBlock> blocks = document.blocks();
        if (index < 0 || index >= blocks.size()) {
            return;
        }
        MarkdownBlock block = blocks.get(index);
        int start = document.blockStart(block);
        String source = document.text().substring(start, document.blockEnd(block));

        // 空行块可能覆盖多行（末尾追加会插入 "\n\n"）。若把前导空行一并交给
        // 编辑控件，首个 span 就落在空行上，那一行解析成 BLANK，没有块级样式类，
        // 于是标记既不淡化、标题颜色也不生效。裁掉前导空行，让编辑控件从用户
        // 真正要写的那一行开始。
        if (block.type() == MarkdownBlock.Type.BLANK) {
            int lead = 0;
            while (lead < source.length() && source.charAt(lead) == '\n') {
                lead++;
            }
            if (lead > 0) {
                start += lead;
                source = source.substring(lead);
            }
        }

        Node current = blockList.ensureNode(index);
        Insets padding = current instanceof Region region && region.getPadding() != null
                ? region.getPadding() : Insets.EMPTY;

        BlockEditor editor = new BlockEditor(index, block, start, source.length(), padding);
        suppress = true;
        try {
            editor.area.replaceText(source);
        } finally {
            suppress = false;
        }
        applyStyles(editor);
        installKeyHandlers(editor);
        blockList.setEditorNode(index, editor.container);
        activeEditor = editor;

        Platform.runLater(() -> {
            if (activeEditor != editor) {
                return;
            }
            editor.area.applyCss();
            editor.area.layout();
            int caret;
            if (caretToEnd) {
                caret = editor.area.getLength();
            } else if (fromClick) {
                caret = clickToLocalIndex(editor);
            } else {
                caret = 0;
            }
            editor.area.moveTo(Math.max(0, Math.min(caret, editor.area.getLength())));
            editor.area.requestFocus();
            editor.area.requestFollowCaret();
            updateCoordinate(editor.startOffset + editor.area.getCaretPosition());
        });
    }

    private int clickToLocalIndex(BlockEditor editor) {
        Bounds bounds = editor.area.localToScene(editor.area.getBoundsInLocal());
        if (bounds == null) {
            return 0;
        }
        try {
            double x = lastPressSceneX - bounds.getMinX();
            double y = lastPressSceneY - bounds.getMinY();
            return editor.area.hit(x, y).getInsertionIndex();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    // ---- 编辑行为 ----

    private void installKeyHandlers(BlockEditor editor) {
        StyleClassedTextArea area = editor.area;

        area.textProperty().addListener((obs, oldValue, newValue) -> {
            if (suppress || activeEditor != editor) {
                return;
            }
            onEditorTextChanged(editor, newValue);
        });

        area.caretPositionProperty().addListener((obs, oldValue, value) -> {
            if (activeEditor == editor) {
                updateCoordinate(editor.startOffset + value);
            }
        });

        area.focusedProperty().addListener((obs, oldValue, focused) -> {
            if (!focused && activeEditor == editor) {
                Platform.runLater(() -> {
                    if (activeEditor == editor && !area.isFocused()) {
                        commitEditing();
                    }
                });
            }
        });

        area.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            KeyCode code = event.getCode();
            if (event.isShortcutDown() && code == KeyCode.Z) {
                if (event.isShiftDown()) {
                    redo();
                } else {
                    undo();
                }
                event.consume();
                return;
            }
            if (event.isShortcutDown() && code == KeyCode.Y) {
                redo();
                event.consume();
                return;
            }
            if (code == KeyCode.ESCAPE) {
                commitEditing();
                event.consume();
                return;
            }
            if (code == KeyCode.ENTER && !event.isShortcutDown() && !event.isShiftDown()) {
                insertNewline(editor);
                event.consume();
                return;
            }
            if (code == KeyCode.BACK_SPACE && area.getCaretPosition() == 0
                    && area.getSelection().getLength() == 0 && !editor.isFirstBlock()) {
                mergeWithPrevious(editor);
                event.consume();
                return;
            }
            if (code == KeyCode.UP && area.getCaretPosition() == 0
                    && area.getSelection().getLength() == 0) {
                moveToAdjacentBlock(editor, -1, true);
                event.consume();
                return;
            }
            if (code == KeyCode.DOWN && area.getCaretPosition() == area.getLength()
                    && area.getSelection().getLength() == 0) {
                moveToAdjacentBlock(editor, 1, false);
                event.consume();
                return;
            }
            if (code == KeyCode.TAB) {
                area.replaceSelection("    ");
                event.consume();
            }
        });
    }

    private void onEditorTextChanged(BlockEditor editor, String newValue) {
        String current = document.text();
        int start = Math.min(editor.startOffset, current.length());
        int end = Math.min(start + editor.length, current.length());
        if (current.substring(start, end).equals(newValue)) {
            return;
        }
        history.record(current);
        document = document.replaceRange(start, end, newValue);
        editor.length = newValue.length();
        dirtyInEditor = true;
        sourceStale = true;
        markDownText.set(document.text());

        // 块类型可能因这次输入而改变（例如在段首打出 "# " 变成标题），
        // 必须始终重新取块，否则样式会停留在旧类型上。
        editor.block = blockAtLocalOffset(start, editor.area.getCaretPosition());
        applyStyles(editor);
        updateHeadings();
    }

    /**
     * 判定编辑控件里某个局部偏移处对应的块。
     *
     * <p>不能只看 {@code editor.startOffset}：末尾追加入口插入的 {@code "\n\n"}
     * 会让空行块覆盖多行，编辑控件因此带着前导空行，起始偏移永远落在空行上，
     * 每次都解析成 {@link MarkdownBlock.Type#BLANK}。空行块没有块级样式类，
     * 表现就是“在结尾继续写，输入的内容完全没有样式”。</p>
     *
     * <p>这里按具体偏移定位：光标处用于判定当前块，各个 span / 段落各自按
     * 自己的偏移取块，因此同一个编辑控件里的标题行和新段落能各得其份。</p>
     */
    private MarkdownBlock blockAtLocalOffset(int startOffset, int localOffset) {
        String docText = document.text();
        int docOffset = Math.max(0, Math.min(startOffset + Math.max(0, localOffset), docText.length()));
        return document.blockAtOffset(docOffset);
    }

    /**
     * 回车：按块类型给出符合 Markdown 语义的换行。
     * 列表/引用续写前缀；空列表项则退出列表；标题与段落另起一段。
     */
    private void insertNewline(BlockEditor editor) {
        MarkdownBlock block = editor.block;
        String paragraph = editor.currentParagraphText();

        if (block.type() == MarkdownBlock.Type.FENCED_CODE) {
            editor.area.replaceSelection("\n");
            return;
        }
        if (block.type().isList() || block.type() == MarkdownBlock.Type.QUOTE) {
            String marker = markerOf(block, paragraph);
            if (marker != null && paragraph.trim().equals(marker.trim())) {
                // 空条目再回车：清掉这一行的标记，等于退出列表/引用
                int paragraphIndex = editor.area.getCurrentParagraph();
                int from = editor.area.getAbsolutePosition(paragraphIndex, 0);
                int to = from + paragraph.length();
                editor.area.replaceText(from, to, "");
                return;
            }
            String prefix = continuationPrefix(block, paragraph);
            editor.area.replaceSelection("\n" + prefix);
            return;
        }
        // 标题/段落：光标在块中间时拆分段落；在块末尾时另起一个新块。
        int caret = editor.area.getCaretPosition();
        boolean atBlockEnd = caret == editor.area.getLength();
        if (!atBlockEnd) {
            editor.area.replaceSelection("\n\n");
            return;
        }
        int docEnd = editor.startOffset + editor.area.getLength();
        String docText = document.text();
        boolean lineBreakFollows = docEnd < docText.length() && docText.charAt(docEnd) == '\n';
        if (lineBreakFollows) {
            int next = editor.index + 1;
            commitEditing();
            if (next < document.blocks().size()) {
                openEditor(next, false, false);
            }
            return;
        }
        // 后面没有换行：补一个空行，然后停在新块里继续写
        editor.area.replaceSelection("\n\n");
        editor.area.moveTo(editor.area.getLength());
    }

    /** 当前段落若是空条目，返回其标记；否则返回 null。 */
    private static String markerOf(MarkdownBlock block, String paragraph) {
        if (block.type() == MarkdownBlock.Type.QUOTE) {
            return ">";
        }
        if (block.type().isList()) {
            String trimmed = paragraph.trim();
            int i = 0;
            while (i < trimmed.length() && (Character.isDigit(trimmed.charAt(i)))) {
                i++;
            }
            if (i > 0 && i < trimmed.length()
                    && (trimmed.charAt(i) == '.' || trimmed.charAt(i) == ')')) {
                return trimmed.substring(0, i + 1);
            }
            if (!trimmed.isEmpty() && "-*+".indexOf(trimmed.charAt(0)) >= 0) {
                return String.valueOf(trimmed.charAt(0));
            }
        }
        return null;
    }

    /** 回车后新行应带的前缀。 */
    private static String continuationPrefix(MarkdownBlock block, String firstLine) {
        int indentEnd = 0;
        while (indentEnd < firstLine.length()
                && (firstLine.charAt(indentEnd) == ' ' || firstLine.charAt(indentEnd) == '\t')) {
            indentEnd++;
        }
        String indent = firstLine.substring(0, indentEnd);

        if (block.type() == MarkdownBlock.Type.QUOTE) {
            return indent + "> ";
        }
        if (block.type().isList()) {
            String trimmed = firstLine.substring(indentEnd);
            if (trimmed.isEmpty()) {
                return indent;
            }
            char first = trimmed.charAt(0);
            if (first == '-' || first == '*' || first == '+') {
                return indent + first + " "
                        + (block.type() == MarkdownBlock.Type.TASK_ITEM ? "[ ] " : "");
            }
            int i = 0;
            while (i < trimmed.length() && Character.isDigit(trimmed.charAt(i))) {
                i++;
            }
            if (i > 0 && i < trimmed.length()
                    && (trimmed.charAt(i) == '.' || trimmed.charAt(i) == ')')) {
                int next;
                try {
                    next = Integer.parseInt(trimmed.substring(0, i)) + 1;
                } catch (NumberFormatException ex) {
                    next = 1;
                }
                return indent + next + trimmed.charAt(i) + " ";
            }
        }
        return indent;
    }

    private void mergeWithPrevious(BlockEditor editor) {
        int offset = editor.startOffset;
        String text = document.text();
        if (offset <= 0 || offset > text.length()) {
            return;
        }
        history.record(text);
        activeEditor = null;
        document = document.replaceRange(offset - 1, offset, "");
        markDownText.set(document.text());
        sourceStale = true;
        int caret = offset - 1;
        int index = document.blockIndexAtOffset(caret);
        String source = document.blockSource(document.blocks().get(index));
        renderAll();
        updateHeadings();
        openEditor(index, false, false);
        if (activeEditor != null) {
            int local = Math.max(0, Math.min(caret - document.blockStart(document.blocks().get(index)),
                    activeEditor.area.getLength()));
            activeEditor.area.moveTo(local);
            updateCoordinate(caret);
        }
        if (source.isEmpty()) {
            scrollToOffset(caret);
        }
    }

    private void moveToAdjacentBlock(BlockEditor editor, int delta, boolean caretToEnd) {
        int target = editor.index + delta;
        if (target < 0 || target >= document.blocks().size()) {
            return;
        }
        int offset = document.blockStart(document.blocks().get(target));
        commitEditing();
        activateBlockAtOffset(offset, caretToEnd);
    }

    // ---- 行内样式 ----

    private void applyStyles(BlockEditor editor) {
        StyleClassedTextArea area = editor.area;

        // 必须逐段落处理。{@link InlineMarkdown} 是单块（单行）的行内解析器，
        // 回车会在编辑控件里插入 "\n\n"，控件内因此可能同时包含多个块；
        // 一次性传入多行会给整篇塌缩成一个无样式的 span，光标所在块的样式
        // 就被套到了全部段落上（新段落显示成标题、结尾继续写时丢样式）。
        //
        // 另外块级样式（标题字号等）必须同时挂到字符样式上：RichTextFX 把段落
        // 样式类放在 ParagraphText 上，而字号、字重要求直接命中 Text 节点才有效果。
        for (int i = 0; i < area.getParagraphs().size(); i++) {
            int paragraphStart = area.getAbsolutePosition(i, 0);
            String paragraphText = area.getParagraph(i).getText();
            MarkdownBlock paragraphBlock =
                    blockAtLocalOffset(editor.startOffset, paragraphStart);
            Collection<String> blockClasses = paragraphClassesFor(paragraphBlock);

            // 公式块的 $$ 定界符通常跨行（$$\n...\n$$），逐段的单行解析
            // 配不上定界符，结果 $$ 不淡化、内容也没有公式配色。
            // 这里整块按公式处理：$$ 当标记淡化，其余都是 LaTeX。
            if (paragraphBlock.type() == MarkdownBlock.Type.MATH) {
                if (!paragraphText.isEmpty()) {
                    styleMathParagraph(area, paragraphText, paragraphStart);
                }
                area.setParagraphStyle(i, Collections.emptyList());
                continue;
            }

            // 空段没有字符可样式化，挂段落样式即可
            if (!paragraphText.isEmpty()) {
                List<InlineMarkdown.Span> spans = InlineMarkdown.parse(paragraphText);
                StyleSpansBuilder<Collection<String>> builder = new StyleSpansBuilder<>();
                if (spans.isEmpty()) {
                    builder.add(blockClasses, paragraphText.length());
                } else {
                    for (InlineMarkdown.Span span : spans) {
                        // 搜索命中按字符切分，而不是整段染色：
                        // 否则整行都会被标成命中，看不出命中的是哪几个字。
                        String spanText = span.text(paragraphText);
                        int globalStart = editor.startOffset + paragraphStart + span.start();
                        for (int[] run : BlockRenderer.splitByHits(spanText, globalStart, searchHits)) {
                            List<String> classes = new ArrayList<>(classesFor(span));
                            classes.addAll(blockClasses);
                            if (run[2] == 1) {
                                classes.add("md-search-hit");
                            }
                            builder.add(classes.isEmpty() ? Collections.emptyList() : classes,
                                    run[1] - run[0]);
                        }
                    }
                }
                try {
                    area.setStyleSpans(paragraphStart, builder.create());
                } catch (IllegalArgumentException ex) {
                    // 单个段落失败不牵连其他段落
                }
            }

            // 段落样式继续保留：它负责段落级的背景、行距一类效果
            area.setParagraphStyle(i, blockClasses);
        }
    }

    /** 编辑态的公式行：{@code $$} 定界符淡化，其余内容按 LaTeX 显示。 */
    private void styleMathParagraph(StyleClassedTextArea area, String text, int paragraphStart) {
        StyleSpansBuilder<Collection<String>> builder = new StyleSpansBuilder<>();
        int i = 0;
        while (i < text.length()) {
            int next = text.indexOf("$$", i);
            if (next < 0) {
                builder.add(List.of("md-math"), text.length() - i);
                break;
            }
            if (next > i) {
                builder.add(List.of("md-math"), next - i);
            }
            builder.add(List.of("md-marker"), 2);
            i = next + 2;
        }
        if (i == 0 && text.isEmpty()) {
            return;
        }
        try {
            area.setStyleSpans(paragraphStart, builder.create());
        } catch (IllegalArgumentException ex) {
            // 单段样式失败不牵连其他段落
        }
    }

    private Collection<String> classesFor(InlineMarkdown.Span span) {
        if (span.marker()) {
            return List.of("md-marker");
        }
        List<String> classes = new ArrayList<>(2);
        for (InlineMarkdown.Style style : span.styles()) {
            switch (style) {
                case STRONG -> classes.add("md-strong");
                case EM -> classes.add("md-em");
                case DEL -> classes.add("md-del");
                case CODE -> classes.add("md-code-inline");
                case LINK, IMAGE -> classes.add("md-link");
                case ESCAPED -> classes.add("md-escaped");
                case MATH -> {
                    // 编辑态保留 LaTeX 原文可改；淡化标记靠 md-math 区分
                    classes.add("md-math");
                }
                case TEXT -> {
                }
            }
        }
        return classes.isEmpty() ? Collections.emptyList() : classes;
    }

    /**
     * 给编辑控件里已存在的命中文字补底色。
     *
     * <p>{@link org.fxmisc.richtext.TextExt} 的背景色是 Java 属性，
     * CSS 的 {@code -fx-background-color} 对它无效（实测为 null），
     * 只能等节点创建后直接下发。文本变化会重建节点，所以每次
     * 应用样式后都要补一次。</p>
     */
    private void paintSearchHitBackground(StyleClassedTextArea area) {
        for (var node : area.lookupAll(".md-search-hit")) {
            if (node instanceof org.fxmisc.richtext.TextExt text
                    && !BlockRenderer.SEARCH_HIT_BG.equals(text.getBackgroundColor())) {
                text.setBackgroundColor(BlockRenderer.SEARCH_HIT_BG);
            }
        }
    }

    /**
     * 编辑态行内字体修正：中文回退字体丢失粗体字重、CJK 字体没有斜体字形。
     *
     * <p>RichTextFX 在布局阶段按样式类创建 {@link org.fxmisc.richtext.TextExt}
     * 节点，所以这里在布局后统一检查文本节点：含中文且当前字体覆盖不了时，
     * 显式换成 CJK 字体；需要斜体但字体没有斜体字形时，用剪切变换模拟倾斜。</p>
     */
    private void applyInlineFontSupport(StyleClassedTextArea area) {
        for (var node : area.lookupAll(".text")) {
            if (!(node instanceof org.fxmisc.richtext.TextExt text)) {
                continue;
            }
            String content = text.getText();
            if (content == null || content.isEmpty()) {
                continue;
            }
            boolean code = text.getStyleClass().contains("md-code-inline");
            boolean strong = text.getStyleClass().contains("md-strong");
            boolean heading = text.getStyleClass().stream().anyMatch(c -> c.startsWith("md-h"));
            boolean em = text.getStyleClass().contains("md-em");
            if ((strong || heading) && InlineFonts.containsCjk(content)) {
                String preferred = code ? InlineFonts.monoFamily() : areaFamily();
                String desired = InlineFonts.ensureCoverage(preferred, content, code);
                String current = text.getFont() == null ? null : text.getFont().getFamily();
                if (!desired.equals(current)) {
                    text.setStyle("-fx-font-family: \"" + desired.replace("\"", "") + "\";");
                    text.applyCss();
                }
            } else if (!text.getStyle().isEmpty() && text.getStyle().contains("font-family")) {
                // 加粗标记被删掉后恢复继承编辑区字体
                text.setStyle("");
                text.applyCss();
            }
            InlineFonts.applyOblique(text, em);
        }
    }

    private static Collection<String> paragraphClassesFor(MarkdownBlock block) {
        return switch (block.type()) {
            case HEADING, SETEXT_HEADING -> List.of("md-h" + block.headingLevel());
            case FENCED_CODE -> List.of("md-code-para");
            case QUOTE -> List.of("md-quote-para");
            default -> Collections.emptyList();
        };
    }

    /** 字号/字体变更后重建渲染器并重绘，正在编辑的块会被收起。 */
    private void applyFontSettings() {
        if (sourceMode) {
            return;
        }
        commitEditing();
        rebuildRenderer();
        renderAll();
    }

    private static String areaFamily() {
        String family = Options.getFontFamily();
        return family == null || family.isBlank() ? "SansSerif" : family;
    }

    /** 源码模式等宽字体：与原 MarkdownEditor.css 的候选顺序保持一致。 */
    private static Font sourceFont() {
        List<String> families = Font.getFamilies();
        for (String candidate : List.of("Consolas", "DejaVu Sans Mono", "Lucida Sans Typewriter", "Monospaced")) {
            if (families.contains(candidate)) {
                return Font.font(candidate, 14);
            }
        }
        return Font.font("Monospaced", 14);
    }

    // ---- 源码模式 ----

    /** 模型内容变化：编辑时同步文档、标题与大纲；样式变化忽略。 */
    private void onSourceContentChange(ContentChange change) {
        if (!change.isEdit() || suppress) {
            return;
        }
        // 每次按键都对几 MB 文本做 splitLines + 分块解析会卡住输入；
        // 这里只打标记，停顿后统一重建文档与标题大纲。
        sourceDirty = true;
        sourceStale = false;
        sourcePause.playFromStart();
    }

    /** 整篇文本全局偏移换算成 TextPos（行号 + 行内偏移）。 */
    private TextPos sourceTextPos(int offset) {
        StyledTextModel model = sourceArea.getModel();
        if (model == null) {
            return TextPos.ZERO;
        }
        int clamped = Math.max(0, Math.min(offset, document.text().length()));
        int line = document.offsetToLine(clamped);
        if (line >= model.size()) {
            return model.getDocumentEnd();
        }
        int column = clamped - document.lineStart(line);
        return TextPos.ofLeading(line, Math.min(column, model.getPlainText(line).length()));
    }

    /** TextPos（行号 + 行内偏移）换算成整篇文本的全局偏移。 */
    private int sourceOffset(TextPos pos) {
        if (pos == null) {
            return 0;
        }
        StyledTextModel model = sourceArea.getModel();
        if (model == null) {
            return 0;
        }
        int index = Math.max(0, Math.min(pos.index(), model.size() - 1));
        if (index < document.lineCount()) {
            return document.lineStart(index)
                    + Math.max(0, Math.min(pos.offset(), model.getPlainText(index).length()));
        }
        // 源码编辑尚未落盘时行数可能多于旧 document，逐个累加兜底
        int offset = 0;
        for (int i = 0; i < index; i++) {
            offset += model.getPlainText(i).length() + 1;
        }
        return offset + Math.max(0, Math.min(pos.offset(), model.getPlainText(index).length()));
    }

    private void updateSourceCoordinate(TextPos pos) {
        if (sourceDirty) {
            // 文档尚未重建，先用模型里的行号即时反馈
            coordinate.set((pos.index() + 1) + ":" + pos.offset());
            return;
        }
        updateCoordinate(sourceOffset(pos));
    }

    /** 源码模式选区文本，跨行以 \n 连接。 */
    private String selectedSourceText() {
        SelectionSegment selection = sourceArea.getSelection();
        if (selection == null || selection.isCollapsed()) {
            return "";
        }
        StyledTextModel model = sourceArea.getModel();
        if (model == null) {
            return "";
        }
        TextPos min = selection.getMin();
        TextPos max = selection.getMax();
        StringBuilder sb = new StringBuilder();
        int lastIndex = Math.max(0, Math.min(max.index(), model.size() - 1));
        for (int i = min.index(); i <= lastIndex; i++) {
            if (i > min.index()) {
                sb.append('\n');
            }
            String line = model.getPlainText(i);
            int from = i == min.index() ? Math.min(min.offset(), line.length()) : 0;
            int to = i == lastIndex ? Math.min(max.offset(), line.length()) : line.length();
            if (to > from) {
                sb.append(line, from, to);
            }
        }
        return sb.toString();
    }

    // ---- 状态同步 ----

    private void updateCoordinate(int offset) {
        int clamped = Math.max(0, Math.min(offset, document.text().length()));
        int line = document.offsetToLine(clamped);
        coordinate.set((line + 1) + ":" + (clamped - document.lineStart(line)));
    }

    private void updateHeadings() {
        List<Heading> found = new ArrayList<>();
        for (MarkdownBlock block : document.blocks()) {
            if (!block.type().isHeading()) {
                continue;
            }
            String line = document.line(block.startLine());
            String raw = block.type() == MarkdownBlock.Type.HEADING
                    ? BlockRenderer.stripAtxHeading(line) : line;
            String text = headingTextCache.get(raw);
            if (text == null) {
                text = InlineMarkdown.visibleText(raw);
                headingTextCache.put(raw, text);
            }
            text = text.trim();
            if (text.isEmpty()) {
                continue;
            }
            found.add(new Heading(block.startLine(), block.headingLevel(), text));
        }
        if (!found.equals(headings)) {
            headings.setAll(found);
            title.set(document.text());
        }
    }

    private void scrollToOffset(int offset) {
        int index = document.blockIndexAtOffset(Math.max(0, Math.min(offset, document.text().length())));
        if (index < 0 || index >= blockList.blockCount()) {
            return;
        }
        Platform.runLater(() -> {
            blockList.ensureNode(index);
            contentRoot.applyCss();
            contentRoot.layout();
            double total = Math.max(1, blockList.totalHeight());
            double contentHeight = Math.max(total, contentRoot.getHeight());
            double target = blockList.topOf(index) / contentHeight;
            scrollPane.setVvalue(Math.max(0, Math.min(1, target)));
            blockList.refreshVisible();
        });
    }

    // ---- 块编辑控件 ----

    private final class BlockEditor {
        private final int index;
        private MarkdownBlock block;
        private final int startOffset;
        private int length;
        private final StyleClassedTextArea area = new StyleClassedTextArea() {
            @Override
            protected void layoutChildren() {
                super.layoutChildren();
                // setStyleSpans 只登记样式类，真正创建 Text 节点发生在布局阶段，
                // 所以底色必须在布局后补；滚动、重排都会走到这里，不会漏。
                paintSearchHitBackground(this);
                applyInlineFontSupport(this);
            }
        };
        private final StackPane container = new StackPane();

        private BlockEditor(int index, MarkdownBlock block, int startOffset, int length, Insets padding) {
            this.index = index;
            this.block = block;
            this.startOffset = startOffset;
            this.length = length;
            area.setWrapText(true);
            area.getStyleClass().add("md-editor-area");
            // 就地编辑控件跟随设置里的字号/字体
            // 设置未加载时 getFontSize() 可能是 0，写进 -fx-font-size 会让文字消失
            int fontSize = Options.getFontSize();
            if (fontSize <= 0) {
                fontSize = Options.DEF_FONT_SIZE;
            }
            area.setStyle("-fx-font-size: " + fontSize
                    + "px; -fx-font-family: \"" + areaFamily() + "\";");
            area.setMaxWidth(Double.MAX_VALUE);
            // autoHeight 关闭时 RichTextFX 的 pref 高度有 100px 下限，
            // 一行文字进入编辑态会被撑成一个大空盒子；开启后按段落实际高度计算。
            area.setAutoHeight(true);
            area.setPrefHeight(Region.USE_COMPUTED_SIZE);
            // 空块没有文本时高度会塌成一条线，光标几乎看不见，给个下限
            area.setMinHeight(length == 0 ? 28 : Region.USE_COMPUTED_SIZE);
            area.setMaxHeight(Region.USE_PREF_SIZE);
            area.getStylesheets().add("css/wysiwyg.css");

            container.getStyleClass().addAll("md-block", "md-block-editing");
            container.setPadding(padding);
            container.getChildren().add(area);
            container.setAlignment(Pos.TOP_LEFT);
            StackPane.setAlignment(area, Pos.TOP_LEFT);
            VBox.setVgrow(container, Priority.NEVER);
            container.setOnMousePressed(event -> area.requestFocus());
        }

        private boolean isFirstBlock() {
            return index == 0;
        }

        private String currentParagraphText() {
            int paragraph = area.getCurrentParagraph();
            return paragraph >= 0 && paragraph < area.getParagraphs().size()
                    ? area.getParagraph(paragraph).getText() : "";
        }
    }
}
