package com.ggx.markbook.editor.wysiwyg;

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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        // 公式先抽成占位符再交给 flexmark：它不认识 $...$，会把公式里的
        // _ ^ * 当成强调或转义，渲染出来就是错的。占位符都是纯字母数字，
        // 不会被任何扩展改写，渲染完再换回内嵌图片。
        MathExtraction math = extractMath(markdown);
        String html = RENDERER.render(PARSER.parse(math.markdown()));
        return math.substitute(html);
    }

    /** 抽出公式后的文档，以及把占位符换回图片的映射。 */
    private record MathExtraction(String markdown, Map<String, String> replacements) {

        String substitute(String html) {
            String result = html;
            for (Map.Entry<String, String> entry : replacements.entrySet()) {
                result = result.replace(entry.getKey(), entry.getValue());
            }
            return result;
        }
    }

    private static MathExtraction extractMath(String markdown) {
        List<String> lines = MarkdownBlocks.splitLines(markdown);
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(lines);
        int count = lines.size();

        boolean[] mathLine = new boolean[count];
        boolean[] mathFirst = new boolean[count];
        int[] mathSlot = new int[count];
        boolean[] verbatim = new boolean[count];

        List<String> latexes = new ArrayList<>();
        for (MarkdownBlock block : blocks) {
            boolean isMath = block.type() == MarkdownBlock.Type.MATH;
            boolean keepRaw = block.type() == MarkdownBlock.Type.FENCED_CODE
                    || block.type() == MarkdownBlock.Type.HTML;
            if (isMath) {
                latexes.add(mathLatex(lines, block));
            }
            for (int line = block.startLine(); line <= block.endLine() && line < count; line++) {
                if (isMath) {
                    mathLine[line] = true;
                    mathFirst[line] = line == block.startLine();
                    mathSlot[line] = latexes.size() - 1;
                } else if (keepRaw) {
                    verbatim[line] = true;
                }
            }
        }

        Map<String, String> replacements = new LinkedHashMap<>();
        StringBuilder out = new StringBuilder();
        int token = 0;
        for (int line = 0; line < count; line++) {
            if (line > 0) {
                out.append('\n');
            }
            if (mathLine[line]) {
                if (mathFirst[line]) {
                    String key = "CWMATHTOKEN" + token++ + "X";
                    replacements.put(key, mathImage(latexes.get(mathSlot[line]), true));
                    out.append(key);
                }
                continue;
            }
            String source = lines.get(line);
            if (verbatim[line] || source.indexOf('$') < 0) {
                out.append(source);
                continue;
            }
            // 行内公式逐个替换成占位符
            int cursor = 0;
            StringBuilder lineOut = new StringBuilder();
            for (int[] range : InlineMarkdown.findMathRanges(source)) {
                lineOut.append(source, cursor, range[0]);
                String latex = source.substring(range[1], range[2]);
                boolean display = source.charAt(range[0]) == '$'
                        && range[0] + 1 < source.length()
                        && source.charAt(range[0] + 1) == '$';
                String key = "CWMATHTOKEN" + token++ + "X";
                replacements.put(key, mathImage(latex, display));
                lineOut.append(key);
                cursor = range[3];
            }
            lineOut.append(source.substring(cursor));
            out.append(lineOut);
        }
        return new MathExtraction(out.toString(), replacements);
    }

    /** 公式块的 LaTeX 源码（剔除 {@code $$}）。 */
    private static String mathLatex(List<String> lines, MarkdownBlock block) {
        StringBuilder sb = new StringBuilder();
        for (int line = block.startLine(); line <= block.endLine() && line < lines.size(); line++) {
            if (line > block.startLine()) {
                sb.append('\n');
            }
            sb.append(lines.get(line));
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

    /**
     * 公式图片标签。
     *
     * <p>用内嵌 base64 PNG 而不是 MathJax：导出的 HTML 不依赖任何脚本或网络，
     * 双击就能看到正确的公式。</p>
     */
    private static String mathImage(String latex, boolean display) {
        String uri = MathRenderer.dataUri(latex, display ? 18 : 15);
        if (uri == null) {
            // 公式写错：把原文保留下来，不要静默吞掉用户内容
            return "<code class=\"math-error\">" + escape(latex) + "</code>";
        }
        String cls = display ? "math-display" : "math-inline";
        return "<img class=\"" + cls + "\" src=\"" + uri + "\" alt=\""
                + escape(latex) + "\" />";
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
            ".markdown-body img.math-inline { vertical-align: middle; }",
            ".markdown-body img.math-display { display: block; margin: 12px auto; }",
            ".markdown-body .math-error { background: #fef3c7; color: #b45309; }",
            ".markdown-body hr { border: 0; height: 1px; background: #e6eaf0; margin: 24px 0; }");
}
