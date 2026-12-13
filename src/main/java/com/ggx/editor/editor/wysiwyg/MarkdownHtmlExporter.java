package com.ggx.editor.editor.wysiwyg;

import com.vladsch.flexmark.ext.anchorlink.AnchorLinkExtension;
import com.vladsch.flexmark.ext.attributes.AttributesExtension;
import com.vladsch.flexmark.ext.footnotes.FootnoteExtension;
import com.vladsch.flexmark.ext.gfm.strikethrough.StrikethroughExtension;
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListExtension;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.parser.ParserEmulationProfile;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.misc.Extension;

import java.util.List;

/**
 * 把 Markdown 渲染成自包含的 HTML 文档，用于"导出 HTML"。
 *
 * <p>产物不依赖 WebView、不需要附带 JS，样式全部内联，双击即可在浏览器里查看。</p>
 */
public final class MarkdownHtmlExporter {

    private static final MutableDataSet OPTIONS = buildOptions();
    private static final Parser PARSER = Parser.builder(OPTIONS).build();
    private static final HtmlRenderer RENDERER = HtmlRenderer.builder(OPTIONS).build();

    private MarkdownHtmlExporter() {
    }

    private static MutableDataSet buildOptions() {
        MutableDataSet options = new MutableDataSet();
        options.setFrom(ParserEmulationProfile.GITHUB_DOC);
        List<Extension> extensions = List.of(
                TablesExtension.create(),
                FootnoteExtension.create(),
                AnchorLinkExtension.create(),
                AttributesExtension.create(),
                StrikethroughExtension.create(),
                TaskListExtension.create());
        options.set(Parser.EXTENSIONS, extensions);
        options.set(HtmlRenderer.GENERATE_HEADER_ID, true);
        options.set(HtmlRenderer.SUPPRESS_HTML, false);
        return options;
    }

    public static String renderBody(String markdown) {
        if (markdown == null || markdown.isEmpty()) {
            return "";
        }
        return RENDERER.render(PARSER.parse(markdown));
    }

    public static String renderDocument(String markdown, String title) {
        String safeTitle = escape(title == null ? "" : title);
        return "<!DOCTYPE html>\n"
                + "<html>\n"
                + "<head>\n"
                + "<meta charset=\"utf-8\" />\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />\n"
                + "<title>" + safeTitle + "</title>\n"
                + "<style>\n" + CSS + "\n</style>\n"
                + "</head>\n"
                + "<body>\n"
                + "<article class=\"markdown-body\">\n"
                + renderBody(markdown)
                + "\n</article>\n"
                + "</body>\n"
                + "</html>";
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    public static String documentCss() {
        return CSS;
    }

    private static final String CSS = String.join("\n",
            "body { margin: 0; background: #ffffff; color: #24292f;",
            "  font-family: -apple-system, 'Segoe UI', 'Noto Sans', Helvetica, Arial, sans-serif; }",
            ".markdown-body { max-width: 860px; margin: 0 auto; padding: 48px 24px 80px;",
            "  font-size: 16px; line-height: 1.7; }",
            ".markdown-body h1, .markdown-body h2 { padding-bottom: .3em; border-bottom: 1px solid #e6eaf0; }",
            ".markdown-body h1 { font-size: 2em; }",
            ".markdown-body h2 { font-size: 1.5em; }",
            ".markdown-body h3 { font-size: 1.25em; }",
            ".markdown-body h4 { font-size: 1em; }",
            ".markdown-body h5 { font-size: .875em; }",
            ".markdown-body h6 { font-size: .85em; color: #6b7280; }",
            ".markdown-body a { color: #2f6feb; text-decoration: none; }",
            ".markdown-body a:hover { text-decoration: underline; }",
            ".markdown-body code { background: #f1f3f6; border-radius: 4px; padding: .15em .35em;",
            "  font-family: 'Consolas', 'DejaVu Sans Mono', monospace; font-size: .9em; }",
            ".markdown-body pre { background: #f6f8fa; border-radius: 8px; padding: 14px 16px; overflow: auto; }",
            ".markdown-body pre code { background: transparent; padding: 0; }",
            ".markdown-body blockquote { margin: 0; padding: 0 1em; color: #6b7280;",
            "  border-left: 4px solid #e6eaf0; }",
            ".markdown-body table { border-collapse: collapse; display: block; overflow: auto; }",
            ".markdown-body th, .markdown-body td { border: 1px solid #e6eaf0; padding: 6px 12px; }",
            ".markdown-body th { background: #fafbfc; }",
            ".markdown-body img { max-width: 100%; }",
            ".markdown-body hr { border: 0; height: 1px; background: #e6eaf0; margin: 24px 0; }");
}
