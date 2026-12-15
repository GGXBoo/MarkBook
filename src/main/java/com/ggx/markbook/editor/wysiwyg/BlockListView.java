package com.ggx.markbook.editor.wysiwyg;

import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Region;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按视口虚拟化的块列表容器。
 *
 * <p>大文档（几万到几十万个块）如果一次性为每个块创建 JavaFX 节点树，
 * 打开一个 1MB 的 Markdown 就要十几秒、占用上 GB 内存。本容器只创建
 * 视口附近（含缓冲）的块节点，其余块用估算高度占位；块真正渲染后，
 * 把实测高度回写，滚动条位置因此逐步收敛到准确值。</p>
 *
 * <p>它对外保持"第 i 个块"的按索引访问语义，编辑中的块节点会被固定保留，
 * 不随视口滚动被回收。</p>
 */
final class BlockListView extends Region {

    /** 估算高度后，视口上下额外保留的像素范围，滚动时不至于出现空白。 */
    private static final double BUFFER_PIXELS = 600;

    private MarkdownDocument document = MarkdownDocument.empty();
    private BlockRenderer renderer;
    private double bodySize = 15;

    /** 每个块的当前高度（估算值或实测值）。 */
    private double[] heights = new double[0];
    /** 前缀高度：{@code tops[i]} 是第 i 个块的顶部 y，{@code tops[n]} 是总高。 */
    private double[] tops = new double[]{0};
    private double totalHeight;

    private double measuredWidth = -1;

    /** 当前已创建节点的块下标 → 节点。只包含视口附近与编辑中的块。 */
    private final Map<Integer, Node> nodes = new HashMap<>();
    private int editorIndex = -1;

    private ScrollPane scrollPane;
    private int rangeStart = 0;
    private int rangeEnd = -1;
    private boolean refreshing;

    BlockListView() {
        getStyleClass().add("md-document");
        // 自己负责子节点定位，不依赖 Region 的默认布局（Region 本来也不排子节点）
        setManaged(true);
    }

    void setScrollPane(ScrollPane scrollPane) {
        this.scrollPane = scrollPane;
    }

    /** 换文档/换渲染器：重新估算高度，清空旧节点，只创建视口附近的节点。 */
    void setContent(MarkdownDocument document, BlockRenderer renderer) {
        this.document = document == null ? MarkdownDocument.empty() : document;
        this.renderer = renderer;
        this.bodySize = renderer == null ? 15 : renderer.bodySize();
        editorIndex = -1;
        nodes.clear();
        getChildren().clear();
        estimateAll();
        rangeStart = 0;
        rangeEnd = -1;
        refreshVisible();
        requestLayout();
    }

    /** 只更新渲染器（搜索命中/字体变化）但保留文档与估算。 */
    void setRenderer(BlockRenderer renderer) {
        this.renderer = renderer;
        if (renderer != null) {
            this.bodySize = renderer.bodySize();
        }
    }

    /**
     * 替换渲染器并重建当前可见块节点（如切换只读/编辑态）。
     * 不重新估算高度、不触碰文档，几十毫秒即可完成。
     */
    void replaceRenderer(BlockRenderer renderer) {
        this.renderer = renderer;
        if (renderer != null) {
            this.bodySize = renderer.bodySize();
        }
        if (document.blocks().isEmpty()) {
            return;
        }
        List<Integer> stale = new ArrayList<>();
        for (Integer index : nodes.keySet()) {
            if (index != editorIndex) {
                stale.add(index);
            }
        }
        for (Integer index : stale) {
            removeNode(index);
        }
        rangeStart = 0;
        rangeEnd = -1;
        refreshVisible();
        requestLayout();
    }

    int blockCount() {
        return document.blocks().size();
    }

    double topOf(int index) {
        int i = Math.max(0, Math.min(index, heights.length));
        return tops[i];
    }

    double heightOf(int index) {
        if (index < 0 || index >= heights.length) {
            return 0;
        }
        return heights[index];
    }

    double totalHeight() {
        return totalHeight;
    }

    /** 返回第 index 个块当前已创建的节点；未创建则返回 null。 */
    Node nodeFor(int index) {
        return nodes.get(index);
    }

    /** 确保第 index 个块的节点存在（即使不在视口内也创建），用于就地编辑。 */
    Node ensureNode(int index) {
        Node existing = nodes.get(index);
        if (existing != null) {
            return existing;
        }
        Node created = createNode(index);
        if (created != null) {
            nodes.put(index, created);
            getChildren().add(created);
            requestLayout();
        }
        return created;
    }

    /** 把某个块替换为编辑控件节点（编辑中的节点不随视口回收）。 */
    void setEditorNode(int index, Node node) {
        if (node == null) {
            return;
        }
        editorIndex = index;
        Node old = nodes.put(index, node);
        if (old != node && old != null) {
            getChildren().remove(old);
        }
        if (!getChildren().contains(node)) {
            getChildren().add(node);
        }
        requestLayout();
    }

    /** 编辑结束：把某个块换回静态视图节点。 */
    void restoreNode(int index, Node node) {
        if (index == editorIndex) {
            editorIndex = -1;
        }
        if (node == null) {
            removeNode(index);
            return;
        }
        Node old = nodes.put(index, node);
        if (old != node && old != null) {
            getChildren().remove(old);
        }
        if (!getChildren().contains(node)) {
            getChildren().add(node);
        }
        requestLayout();
    }

    private void removeNode(int index) {
        Node old = nodes.remove(index);
        if (old != null) {
            getChildren().remove(old);
        }
    }

    /** 视口滚动/尺寸变化时调用：更新需要保留的块节点范围。 */
    void refreshVisible() {
        if (refreshing) {
            return;
        }
        refreshing = true;
        try {
            if (document.blocks().isEmpty() || renderer == null) {
                rangeStart = 0;
                rangeEnd = -1;
                return;
            }
            double viewTop;
            double viewHeight;
            Bounds viewport = scrollPane == null ? null : scrollPane.getViewportBounds();
            if (scrollPane != null && viewport != null && getScene() != null) {
                Point2D paneInScene = localToScene(0, 0);
                Bounds scrollInScene = scrollPane.localToScene(scrollPane.getBoundsInLocal());
                viewTop = scrollInScene.getMinY() - paneInScene.getY();
                viewHeight = viewport.getHeight();
            } else {
                viewTop = 0;
                viewHeight = 800;
            }
            double fromY = Math.max(0, viewTop - BUFFER_PIXELS);
            double toY = Math.min(totalHeight, viewTop + viewHeight + BUFFER_PIXELS);
            int start = indexAtY(fromY);
            int end = indexAtY(toY);
            int last = document.blocks().size() - 1;
            start = Math.max(0, Math.min(start, last));
            end = Math.max(start, Math.min(end, last));
            if (start == rangeStart && end == rangeEnd && nodes.size() > 0) {
                return;
            }
            rangeStart = start;
            rangeEnd = end;
            syncNodes();
        } finally {
            refreshing = false;
        }
    }

    private void syncNodes() {
        // 移出视口的节点
        List<Integer> stale = new ArrayList<>();
        for (Integer index : nodes.keySet()) {
            if (index != editorIndex && (index < rangeStart || index > rangeEnd)) {
                stale.add(index);
            }
        }
        for (Integer index : stale) {
            removeNode(index);
        }
        // 视口内新增的块
        for (int i = rangeStart; i <= rangeEnd; i++) {
            if (nodes.containsKey(i)) {
                continue;
            }
            Node created = createNode(i);
            if (created != null) {
                nodes.put(i, created);
                getChildren().add(created);
            }
        }
        requestLayout();
    }

    private Node createNode(int index) {
        if (renderer == null || index < 0 || index >= document.blocks().size()) {
            return null;
        }
        return renderer.render(document, document.blocks().get(index));
    }

    /** 找出 y 坐标所在的块下标（y 在文档总高度之外时收敛到首/末块）。 */
    private int indexAtY(double y) {
        int n = heights.length;
        if (n == 0) {
            return 0;
        }
        int low = 0;
        int high = n - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (tops[mid] <= y) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        return low;
    }

    private void estimateAll() {
        int n = document.blocks().size();
        heights = new double[n];
        double width = measuredWidth > 0 ? measuredWidth : 880;
        for (int i = 0; i < n; i++) {
            heights[i] = estimateHeight(document.blocks().get(i), width);
        }
        recomputeTops();
    }

    private void recomputeTops() {
        int n = heights.length;
        tops = new double[n + 1];
        double sum = 0;
        for (int i = 0; i < n; i++) {
            tops[i] = sum;
            sum += heights[i];
        }
        tops[n] = sum;
        totalHeight = sum;
    }

    // ---- 高度估算 ----

    private double estimateHeight(MarkdownBlock block, double width) {
        double contentWidth = Math.max(160, width - 32);
        double lineHeight = bodyLineHeight();
        switch (block.type()) {
            case BLANK:
                return 22 + 8;
            case THEMATIC_BREAK:
                return 2 + 12;
            case IMAGE:
                return 190;
            case MATH:
                return 88;
            case HEADING:
            case SETEXT_HEADING: {
                double size = headingSize(block.headingLevel());
                double h = size * 1.35 + 12;
                if (block.headingLevel() <= 2) {
                    h += 9;
                }
                return h;
            }
            case PARAGRAPH: {
                int lines = wrappedLineCount(block, contentWidth, bodySize, 0);
                return lines * lineHeight + 4;
            }
            case BULLET_ITEM:
            case ORDERED_ITEM:
            case TASK_ITEM: {
                int lines = wrappedLineCount(block, contentWidth - 32, bodySize, 0);
                return lines * lineHeight + 4;
            }
            case QUOTE: {
                int lines = wrappedLineCount(block, contentWidth - 40, bodySize, 0);
                return lines * (lineHeight + 2) + 8;
            }
            case FENCED_CODE: {
                int codeLines = Math.max(1, contentLineCount(block));
                double h = codeLines * 19 + 20;
                if (!block.info().isEmpty()) {
                    h += 18;
                }
                return h;
            }
            case HTML: {
                int lines = Math.max(1, block.lineCount());
                return lines * 19 + 20;
            }
            case TABLE: {
                // 表格至少两行（表头 + 分隔行），其余是数据行；单元格可能换行
                int rows = Math.max(1, block.lineCount() - 1);
                int cols = Math.max(1, block.tableAlignments().size());
                double cellWidth = Math.max(60, contentWidth / cols);
                double h = 0;
                for (int line = block.startLine(); line <= block.endLine(); line++) {
                    if (line == block.startLine() + 1) {
                        continue; // 分隔行
                    }
                    String raw = document.line(line);
                    int cellLines = 1;
                    for (String cell : BlockRenderer.splitRow(raw)) {
                        cellLines = Math.max(cellLines, wrappedCount(cell, cellWidth - 24, bodySize));
                    }
                    h += cellLines * lineHeight + 12;
                }
                return h;
            }
            default:
                return lineHeight + 4;
        }
    }

    private double bodyLineHeight() {
        return Math.max(16, bodySize * 1.35 + 2);
    }

    private double headingSize(int level) {
        double scale = switch (level) {
            case 1 -> 2.0;
            case 2 -> 1.6;
            case 3 -> 1.33;
            case 4 -> 1.13;
            case 5 -> 1.0;
            default -> 0.93;
        };
        return bodySize * scale;
    }

    private int contentLineCount(MarkdownBlock block) {
        int from = block.startLine() + 1;
        int to = block.endLine();
        if (to >= from && BlockRenderer.isFenceLine(document.line(to))) {
            to--;
        }
        return Math.max(1, to - from + 1);
    }

    /**
     * 粗略估算块换行后的行数。真实排版交给 JavaFX，测量后会用实际高度覆盖。
     */
    private int wrappedLineCount(MarkdownBlock block, double width, double fontSize, int stripFirst) {
        int total = 0;
        for (int line = block.startLine(); line <= block.endLine(); line++) {
            String raw = document.line(line);
            int strip = line == block.startLine() ? stripFirst
                    : Math.min(BlockRenderer.indentWidth(raw), raw.length());
            String body = raw.substring(Math.min(strip, raw.length()));
            // 只用字符数估算行数，避免在打开大文档时对每行做完整行内解析；
            // 视口内的块渲染后会用实测高度覆盖估算值。
            total += wrappedCountByLength(body.length(), width, fontSize);
        }
        return Math.max(1, total);
    }

    private int wrappedCount(String text, double width, double fontSize) {
        int visible = text == null ? 0 : text.length();
        return wrappedCountByLength(visible, width, fontSize);
    }

    /** 中文约等于字号宽，英文数字约 0.56 倍字号。 */
    private int wrappedCountByLength(int chars, double width, double fontSize) {
        if (chars <= 0) {
            return 1;
        }
        double average = fontSize * 0.75;
        double lineChars = Math.max(4, width / average);
        return Math.max(1, (int) Math.ceil(chars / lineChars));
    }

    // ---- 布局 ----

    @Override
    protected double computePrefWidth(double height) {
        return measuredWidth > 0 ? measuredWidth : 880;
    }

    @Override
    protected double computeMinWidth(double height) {
        return 0;
    }

    @Override
    protected double computePrefHeight(double width) {
        return totalHeight;
    }

    @Override
    protected double computeMinHeight(double width) {
        return 0;
    }

    @Override
    protected void layoutChildren() {
        double w = getWidth();
        if (w <= 0) {
            return;
        }
        boolean widthChanged = Math.abs(w - measuredWidth) > 1;
        if (widthChanged) {
            measuredWidth = w;
            // 宽度变了，换行行数变化，按新宽度重新估算高度；
            // 已创建的节点保持不动（包括正在编辑的块），下一轮布局会重新测量并定位
            estimateAll();
            requestLayout();
            refreshVisible();
        }
        // 先测量已创建节点的真实高度，若有变化则统一重算前缀，再摆放
        boolean changed = false;
        Map<Integer, Double> measured = new HashMap<>();
        for (Map.Entry<Integer, Node> entry : nodes.entrySet()) {
            int index = entry.getKey();
            Node node = entry.getValue();
            double pref = node.prefHeight(w);
            if (pref <= 0 || Double.isNaN(pref)) {
                try {
                    node.applyCss();
                } catch (RuntimeException ignored) {
                }
                pref = node.prefHeight(w);
            }
            if (pref > 0 && !Double.isNaN(pref)) {
                measured.put(index, pref);
                if (Math.abs(pref - heights[index]) > 0.5) {
                    changed = true;
                }
            }
        }
        if (changed) {
            for (Map.Entry<Integer, Double> entry : measured.entrySet()) {
                int index = entry.getKey();
                if (index >= 0 && index < heights.length) {
                    heights[index] = entry.getValue();
                }
            }
            recomputeTops();
        }
        for (Map.Entry<Integer, Node> entry : nodes.entrySet()) {
            int index = entry.getKey();
            Node node = entry.getValue();
            double h = index >= 0 && index < heights.length ? heights[index] : node.prefHeight(w);
            node.resizeRelocate(0, tops[index], w, h);
        }
        if (changed) {
            // 高度变了，可能影响可见范围与滚动条，下一帧再校正
            requestLayout();
        }
        refreshVisible();
    }
}
