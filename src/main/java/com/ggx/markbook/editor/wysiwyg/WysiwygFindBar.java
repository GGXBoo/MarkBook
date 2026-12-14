package com.ggx.markbook.editor.wysiwyg;

import com.ggx.markbook.utils.Range;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;

import java.util.ArrayList;
import java.util.List;

/**
 * 所见即所得编辑器上的查找/替换条。
 *
 * <p>复用 {@link MarkdownDocument#find(String)} 做匹配，把命中区间交给编辑器高亮；
 * 替换以"整篇快照"的方式写回，因此是一次可撤销的操作。</p>
 */
public class WysiwygFindBar {

    private final HBox root = new HBox(8);
    private final TextField searchField = new TextField();
    private final TextField replaceField = new TextField();
    private final Label status = new Label();

    private WysiwygEditorPane editor;
    private final List<Range> hits = new ArrayList<>();
    private int activeIndex = -1;

    public WysiwygFindBar() {
        searchField.setPromptText("查找");
        searchField.setPrefWidth(180);
        replaceField.setPromptText("替换为");
        replaceField.setPrefWidth(180);
        status.getStyleClass().add("find-status");

        Button prev = new Button("上一个");
        Button next = new Button("下一个");
        Button replaceAll = new Button("替换全部");
        replaceAll.getStyleClass().add("primary-button");
        Button close = new Button("×");
        close.getStyleClass().add("icon-button");

        prev.setOnAction(event -> move(-1));
        next.setOnAction(event -> move(1));
        replaceAll.setOnAction(event -> doReplaceAll());
        close.setOnAction(event -> hide());

        searchField.textProperty().addListener((obs, oldValue, newValue) -> refresh());
        searchField.setOnAction(event -> move(1));

        root.getStyleClass().add("find-bar");
        root.setAlignment(Pos.CENTER_LEFT);
        root.getChildren().addAll(searchField, prev, next, replaceField, replaceAll, status, close);
        root.setVisible(false);
        root.setManaged(false);
    }

    public HBox getNode() {
        return root;
    }

    public void attach(WysiwygEditorPane editor) {
        this.editor = editor;
    }

    public void show() {
        root.setVisible(true);
        root.setManaged(true);
        String selected = selectedText();
        if (selected != null && !selected.isEmpty() && selected.indexOf('\n') < 0) {
            searchField.setText(selected);
        }
        searchField.requestFocus();
        searchField.selectAll();
        refresh();
    }

    public void hide() {
        root.setVisible(false);
        root.setManaged(false);
        clearHits();
        if (editor != null) {
            editor.clearSearchHits();
        }
    }

    private String selectedText() {
        return editor == null ? null : editor.getSelectedText();
    }

    private void refresh() {
        hits.clear();
        activeIndex = -1;
        if (editor == null) {
            return;
        }
        String needle = searchField.getText();
        if (needle == null || needle.isEmpty()) {
            editor.clearSearchHits();
            status.setText("");
            return;
        }
        List<int[]> found = editor.getDocument().find(needle);
        for (int[] pair : found) {
            hits.add(new Range(pair[0], pair[1]));
        }
        editor.setSearchHits(hits);
        if (!hits.isEmpty()) {
            activeIndex = 0;
            editor.focusHit(hits.get(0));
        }
        updateStatus();
    }

    private void move(int delta) {
        if (hits.isEmpty()) {
            return;
        }
        activeIndex = Math.floorMod(activeIndex + delta, hits.size());
        if (editor != null) {
            editor.focusHit(hits.get(activeIndex));
        }
        updateStatus();
    }

    private void doReplaceAll() {
        if (editor == null || hits.isEmpty()) {
            return;
        }
        String replacement = replaceField.getText();
        editor.replaceAll(replacement == null ? "" : replacement);
        refresh();
    }

    private void updateStatus() {
        if (hits.isEmpty()) {
            status.setText(searchField.getText().isEmpty() ? "" : "0 处");
        } else {
            status.setText((activeIndex + 1) + "/" + hits.size());
        }
    }

    private void clearHits() {
        hits.clear();
        activeIndex = -1;
        status.setText("");
    }
}
