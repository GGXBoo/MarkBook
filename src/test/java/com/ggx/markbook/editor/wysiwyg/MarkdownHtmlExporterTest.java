package com.ggx.markbook.editor.wysiwyg;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkdownHtmlExporterTest {

    @Test
    void rendersCommonBlocks() {
        String html = MarkdownHtmlExporter.renderBody(String.join("\n",
                "# 标题",
                "",
                "正文**加粗**与*斜体*。",
                "",
                "- 一项",
                "",
                "```java",
                "int a = 1;",
                "```"));
        assertTrue(html.contains("<h1"), "heading rendered");
        assertTrue(html.contains("<strong>"), "bold rendered");
        assertTrue(html.contains("<em>"), "italic rendered");
        assertTrue(html.contains("<ul>"), "list rendered");
        assertTrue(html.contains("<code"), "code rendered");
        assertTrue(html.contains("int a = 1;"), "code content preserved");
    }

    @Test
    void rendersTableAndTaskList() {
        String html = MarkdownHtmlExporter.renderBody(String.join("\n",
                "| a | b |",
                "|---|---|",
                "| 1 | 2 |",
                "",
                "- [x] done",
                "- [ ] todo"));
        assertTrue(html.contains("<table"), "table rendered");
        assertTrue(html.contains("<td"), "cell rendered");
        assertTrue(html.contains("checkbox") || html.contains("task-list"), "task list rendered");
    }

    @Test
    void bodyIsEmptyForEmptyMarkdown() {
        assertTrue(MarkdownHtmlExporter.renderBody("").isEmpty());
        assertTrue(MarkdownHtmlExporter.renderBody(null).isEmpty());
    }

    @Test
    void documentIsSelfContained() {
        String doc = MarkdownHtmlExporter.renderDocument("# 标题", "导出测试");
        assertTrue(doc.startsWith("<!DOCTYPE html>"));
        assertTrue(doc.contains("<title>导出测试</title>"));
        assertTrue(doc.contains("<style>"), "styles are inlined");
        assertFalse(doc.contains("<script"), "no JS dependency");
        assertFalse(doc.toLowerCase().contains("webview"), "no WebView dependency");
    }

    @Test
    void titleIsEscaped() {
        String doc = MarkdownHtmlExporter.renderDocument("x", "<b>&\"");
        assertTrue(doc.contains("&lt;b&gt;&amp;&quot;"));
    }

    @Test
    void rawMarkdownSyntaxIsNotLeaked() {
        String html = MarkdownHtmlExporter.renderBody("# 标题\n\n正文**加粗**");
        assertFalse(html.contains("**加粗**"), "markers must be consumed");
        assertFalse(html.contains("# 标题"), "heading marker must be consumed");
    }
}
