package com.ggx.markbook.editor.wysiwyg;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextHistoryTest {

    @Test
    void undoRestoresPreviousText() {
        TextHistory history = new TextHistory();
        history.record("v1");
        assertTrue(history.canUndo());
        assertEquals("v1", history.undo("v2").orElseThrow());
        assertTrue(history.canRedo());
        assertEquals("v2", history.redo("v1").orElseThrow());
    }

    @Test
    void undoOnEmptyStackIsEmpty() {
        TextHistory history = new TextHistory();
        assertFalse(history.canUndo());
        assertTrue(history.undo("x").isEmpty());
        assertFalse(history.canRedo());
        assertTrue(history.redo("x").isEmpty());
    }

    @Test
    void recordClearsRedo() {
        TextHistory history = new TextHistory();
        history.record("a");
        history.undo("b");
        assertTrue(history.canRedo());
        history.record("b");
        assertFalse(history.canRedo());
    }

    @Test
    void duplicateRecordIsIgnored() {
        TextHistory history = new TextHistory();
        history.record("a");
        history.record("a");
        assertEquals(1, history.undoDepth());
    }

    @Test
    void limitDropsOldest() {
        TextHistory history = new TextHistory(2);
        history.record("a");
        history.record("b");
        history.record("c");
        assertEquals(2, history.undoDepth());
        assertEquals("c", history.undo("d").orElseThrow());
        assertEquals("b", history.undo("c").orElseThrow());
        assertFalse(history.canUndo());
    }

    @Test
    void multipleUndoRedoCycleKeepsOrder() {
        TextHistory history = new TextHistory();
        history.record("t1");
        history.record("t2");
        String current = "t3";
        current = history.undo(current).orElseThrow();
        assertEquals("t2", current);
        current = history.undo(current).orElseThrow();
        assertEquals("t1", current);
        current = history.redo(current).orElseThrow();
        assertEquals("t2", current);
    }
}
