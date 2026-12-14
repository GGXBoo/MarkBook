package com.ggx.markbook.editor.wysiwyg;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/**
 * 文档级撤销/重做栈。
 *
 * <p>块内编辑会把整篇文档的快照压栈，因此撤销粒度是"一次编辑会话"，
 * 而不是单个按键——对以块为单位操作的编辑器来说这更符合直觉，
 * 也避免了在多个块编辑器之间同步按键级撤销历史。</p>
 */
public final class TextHistory {

    private static final int DEFAULT_LIMIT = 200;

    private final int limit;
    private final Deque<String> undoStack = new ArrayDeque<>();
    private final Deque<String> redoStack = new ArrayDeque<>();

    public TextHistory() {
        this(DEFAULT_LIMIT);
    }

    public TextHistory(int limit) {
        this.limit = Math.max(1, limit);
    }

    /** 在文本即将改变前记录旧文本。 */
    public void record(String previousText) {
        if (previousText == null) {
            return;
        }
        if (!undoStack.isEmpty() && undoStack.peek().equals(previousText)) {
            redoStack.clear();
            return;
        }
        undoStack.push(previousText);
        while (undoStack.size() > limit) {
            undoStack.removeLast();
        }
        redoStack.clear();
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    /** 返回应恢复到的文本；调用方需传入当前文本以便压入重做栈。 */
    public Optional<String> undo(String currentText) {
        if (undoStack.isEmpty()) {
            return Optional.empty();
        }
        redoStack.push(currentText);
        return Optional.of(undoStack.pop());
    }

    public Optional<String> redo(String currentText) {
        if (redoStack.isEmpty()) {
            return Optional.empty();
        }
        undoStack.push(currentText);
        return Optional.of(redoStack.pop());
    }

    public void clear() {
        undoStack.clear();
        redoStack.clear();
    }

    public int undoDepth() {
        return undoStack.size();
    }
}
