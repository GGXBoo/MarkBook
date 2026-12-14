package com.ggx.markbook.editor.wysiwyg;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 数学公式：行内解析、块切分、渲染与导出。 */
class MathSupportTest {

    /** 跨度必须连续覆盖全文。 */
    private static void assertTiles(String text) {
        int expected = 0;
        for (InlineMarkdown.Span span : InlineMarkdown.parse(text)) {
            assertEquals(expected, span.start(), "contiguous: " + text);
            expected = span.end();
        }
        assertEquals(text.length(), expected, "covers whole text: " + text);
    }

    private static List<InlineMarkdown.Span> mathSpans(String text) {
        return InlineMarkdown.parse(text).stream()
                .filter(s -> s.styles().contains(InlineMarkdown.Style.MATH))
                .toList();
    }

    @Test
    void inlineMathIsRecognised() {
        List<InlineMarkdown.Span> spans = mathSpans("质能方程 $E=mc^2$ 很简洁");
        assertEquals(1, spans.size());
        assertEquals("E=mc^2", spans.get(0).text("质能方程 $E=mc^2$ 很简洁"));
        assertTiles("质能方程 $E=mc^2$ 很简洁");
    }

    @Test
    void mathContentIsNotParsedAsMarkdown() {
        // 公式里的 _ 和 * 不能被当成强调/转义
        String text = "$a_1 * b_2$";
        List<InlineMarkdown.Span> spans = mathSpans(text);
        assertEquals(1, spans.size());
        assertEquals("a_1 * b_2", spans.get(0).text(text));
        assertTrue(spans.get(0).styles().contains(InlineMarkdown.Style.MATH));
    }

    @Test
    void emphasisAcrossMathStillWorks() {
        // 分段解析会让 ** 配对失败；掩码方案必须保住跨公式的加粗
        String text = "**a $x$ b**";
        List<InlineMarkdown.Span> spans = InlineMarkdown.parse(text);
        assertTrue(spans.stream().anyMatch(s -> s.styles().contains(InlineMarkdown.Style.STRONG)
                && s.text(text).equals("a ")), "strong before math: " + spans);
        assertTrue(spans.stream().anyMatch(s -> s.styles().contains(InlineMarkdown.Style.STRONG)
                && s.text(text).equals(" b")), "strong after math: " + spans);
        assertEquals(1, mathSpans(text).size());
        assertTiles(text);
    }

    @Test
    void currencyIsNotMath() {
        // "$5 和 $10" 这类金额不该被当成公式
        assertEquals(0, mathSpans("$5 和 $10").size());
        assertEquals(0, mathSpans("价格是 $ 5").size());
    }

    @Test
    void twoAmountsInOneSentenceDoNotSwallowText() {
        // 回归：一句话里出现两个金额时，朴素配对会把中间整段中文当成公式，
        // 正文被吞掉变成图片。行内公式内容含中文/全角标点必须拒绝。
        String text = "金额不该被当成公式（$5 和 $10），后面还有正文。";
        assertEquals(0, mathSpans(text).size(), "spans=" + InlineMarkdown.parse(text));
        assertEquals(text, InlineMarkdown.visibleText(text), "正文必须完整保留");
        assertTiles(text);
    }

    @Test
    void validInlineMathWithAsciiStillWorks() {
        // 兜底不能把正常公式也挡掉
        List<InlineMarkdown.Span> spans = mathSpans("公式 $\\alpha + \\beta$ 结束");
        assertEquals(1, spans.size());
        assertTiles("公式 $\\alpha + \\beta$ 结束");
    }

    @Test
    void escapedDollarIsNotMath() {
        assertEquals(0, mathSpans("\\$5").size());
    }

    @Test
    void displayMathOnOneLine() {
        String text = "$$E=mc^2$$";
        List<InlineMarkdown.Span> spans = mathSpans(text);
        assertEquals(1, spans.size());
        assertEquals("E=mc^2", spans.get(0).text(text));
        assertTiles(text);
    }

    @Test
    void mathBlockIsOneBlockAndLossless() {
        String doc = "前文\n\n$$\n\\int_0^1 x\\,dx\n$$\n\n后文";
        List<String> lines = MarkdownBlocks.splitLines(doc);
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(lines);
        assertEquals(1, blocks.stream().filter(b -> b.type() == MarkdownBlock.Type.MATH).count());
        MarkdownBlock math = blocks.stream()
                .filter(b -> b.type() == MarkdownBlock.Type.MATH).findFirst().orElseThrow();
        assertEquals(2, math.startLine());
        assertEquals(4, math.endLine());
    }

    @Test
    void unclosedMathDoesNotSwallowRestOfDocument() {
        // 写漏一个 $$ 不应该把后文全吃成公式
        String doc = "$$\nE=mc^2\n\n后面的段落";
        List<MarkdownBlock> blocks = MarkdownBlocks.parse(MarkdownBlocks.splitLines(doc));
        assertEquals(0, blocks.stream().filter(b -> b.type() == MarkdownBlock.Type.MATH).count(),
                "未闭合的 $$ 应退回普通段落");
    }

    @Test
    void rendererDoesNotCrashOnBadInput() {
        assertNotNull(MathRenderer.render("E=mc^2", 16), "valid formula renders");
        // 未知命令：jlatexmath 抛 ParseException，渲染器必须吞掉并返回 null
        assertNull(MathRenderer.render("\\unknowncommand{x}", 16));
        assertFalse(MathRenderer.isValid("\\unknowncommand{x}"));
        assertTrue(MathRenderer.isValid("E=mc^2"));
        assertNull(MathRenderer.render("", 16));
        assertNull(MathRenderer.render(null, 16));
    }

    @Test
    void dataUriIsSelfContained() {
        String uri = MathRenderer.dataUri("a^2+b^2=c^2", 16);
        assertNotNull(uri);
        assertTrue(uri.startsWith("data:image/png;base64,"), uri);
    }

    @Test
    void exportedHtmlEmbedsMathInsteadOfRawLatex() {
        String html = MarkdownHtmlExporter.renderBody("质能方程 $E=mc^2$ 很简洁");
        assertTrue(html.contains("data:image/png;base64,"), "math embedded as image");
        assertTrue(html.contains("math-inline"), "inline class");
        assertFalse(html.contains("$E=mc^2$"), "raw latex must not leak as text");
    }

    @Test
    void exportedDisplayMathIsBlock() {
        String html = MarkdownHtmlExporter.renderBody("$$\nE=mc^2\n$$");
        assertTrue(html.contains("math-display"), html);
    }

    @Test
    void codeBlockDollarIsUntouched() {
        String html = MarkdownHtmlExporter.renderBody("```\n$PATH\n```");
        assertTrue(html.contains("$PATH"), "code content must stay verbatim");
        assertFalse(html.contains("data:image/png"), "no math inside code");
    }
}
