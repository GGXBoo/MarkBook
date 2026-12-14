package com.ggx.markbook.editor.wysiwyg;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把 Markdown 文本切分成 {@link MarkdownBlock} 列表。
 *
 * <p>硬性约束：块序列必须<b>无损覆盖</b>全部行，即
 * {@code String.join("\n", 每块的源文本) == 原文}。
 * 因此这里只做"切分"，绝不改写、规整或丢弃任何字符。</p>
 */
public final class MarkdownBlocks {

    private static final Pattern ATX = Pattern.compile("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?[ \\t]*$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    /** 公式块起始：行首（最多 3 个空格）的 {@code $$}。 */
    private static final Pattern MATH_FENCE = Pattern.compile("^ {0,3}\\$\\$(.*)$");
    private static final Pattern HR = Pattern.compile(
            "^ {0,3}(?:(?:\\*[ \\t]*){3,}|(?:-[ \\t]*){3,}|(?:_[ \\t]*){3,})$");
    private static final Pattern SETEXT = Pattern.compile("^ {0,3}(=+|-+)[ \\t]*$");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)([-*+])([ \\t]+)(.*)$");
    private static final Pattern ORDERED = Pattern.compile("^(\\s*)(\\d{1,9})([.)])([ \\t]+)(.*)$");
    private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\](?:[ \\t]+(.*))?$");
    private static final Pattern QUOTE = Pattern.compile("^ {0,3}>[ \\t]?(.*)$");
    private static final Pattern IMAGE_LINE = Pattern.compile(
            "^\\s*!\\[([^\\]]*)\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)\\s*$");
    private static final Pattern HTML_START = Pattern.compile("^ {0,3}</?[A-Za-z][^>]*>?.*$");
    private static final Pattern TABLE_DELIM = Pattern.compile(
            "^\\s*\\|?\\s*:?-+:?\\s*(?:\\|\\s*:?-+:?\\s*)*\\|?\\s*$");

    private MarkdownBlocks() {
    }

    public static List<String> splitLines(String text) {
        if (text == null || text.isEmpty()) {
            return new ArrayList<>(Collections.singletonList(""));
        }
        List<String> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines.add(text.substring(start, i));
                start = i + 1;
            }
        }
        lines.add(text.substring(start));
        return lines;
    }

    public static List<MarkdownBlock> parse(String text) {
        return parse(splitLines(text));
    }

    public static List<MarkdownBlock> parse(List<String> lines) {
        List<MarkdownBlock> blocks = new ArrayList<>();
        int n = lines.size();
        int i = 0;
        while (i < n) {
            String line = lines.get(i);

            if (isBlank(line)) {
                int j = i;
                while (j + 1 < n && isBlank(lines.get(j + 1))) {
                    j++;
                }
                blocks.add(MarkdownBlock.blank(i, j));
                i = j + 1;
                continue;
            }

            Matcher m = FENCE.matcher(line);
            if (m.matches()) {
                String fence = m.group(1);
                char ch = fence.charAt(0);
                int len = fence.length();
                String info = m.group(2).trim();
                int j = i + 1;
                while (j < n && !isClosingFence(lines.get(j), ch, len)) {
                    j++;
                }
                int end = Math.min(j, n - 1);
                blocks.add(MarkdownBlock.fencedCode(i, end, fence, info));
                i = end + 1;
                continue;
            }

            if (HR.matcher(line).matches()) {
                blocks.add(MarkdownBlock.thematicBreak(i));
                i++;
                continue;
            }

            // $$ ... $$ 公式块：必须排在段落之前，否则会被当成普通段落。
            // 单行写法（$$E=mc^2$$）与多行写法都支持。
            Matcher math = MATH_FENCE.matcher(line);
            if (math.matches()) {
                int end = mathBlockEnd(lines, i, math.group(1));
                if (end >= 0) {
                    blocks.add(MarkdownBlock.math(i, end, "$$"));
                    i = end + 1;
                    continue;
                }
                // 没有闭合：当作普通段落，避免一个写错的 $$ 吞掉后文
            }

            m = ATX.matcher(line);
            if (m.matches()) {
                blocks.add(MarkdownBlock.heading(i, i, m.group(1).length()));
                i++;
                continue;
            }

            m = IMAGE_LINE.matcher(line);
            if (m.matches()) {
                blocks.add(MarkdownBlock.image(i, i, m.group(2), m.group(1)));
                i++;
                continue;
            }

            if (isTableStart(lines, i)) {
                int j = i;
                while (j + 1 < n && !isBlank(lines.get(j + 1)) && lines.get(j + 1).contains("|")) {
                    j++;
                }
                blocks.add(MarkdownBlock.table(i, j, alignments(lines.get(i + 1))));
                i = j + 1;
                continue;
            }

            if (QUOTE.matcher(line).matches()) {
                int j = i;
                while (j + 1 < n && !isBlank(lines.get(j + 1))
                        && QUOTE.matcher(lines.get(j + 1)).matches()) {
                    j++;
                }
                blocks.add(MarkdownBlock.quote(i, j));
                i = j + 1;
                continue;
            }

            MarkdownBlock listBlock = listBlockAt(lines, i);
            if (listBlock != null) {
                blocks.add(listBlock);
                i = listBlock.endLine() + 1;
                continue;
            }

            if (HTML_START.matcher(line).matches()) {
                int j = i;
                while (j + 1 < n && !isBlank(lines.get(j + 1))) {
                    j++;
                }
                blocks.add(MarkdownBlock.html(i, j));
                i = j + 1;
                continue;
            }

            // 段落 / Setext 标题
            if (i + 1 < n && !isBlank(lines.get(i + 1))
                    && SETEXT.matcher(lines.get(i + 1)).matches()) {
                int level = lines.get(i + 1).trim().startsWith("=") ? 1 : 2;
                blocks.add(MarkdownBlock.setextHeading(i, i + 1, level));
                i += 2;
                continue;
            }

            int j = i;
            while (j + 1 < n && !isBlank(lines.get(j + 1)) && !startsBlock(lines, j + 1)) {
                j++;
            }
            blocks.add(MarkdownBlock.paragraph(i, j));
            i = j + 1;
        }
        return blocks;
    }

    private static boolean isClosingFence(String line, char ch, int minLen) {
        String t = line.trim();
        if (t.length() < minLen) {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) != ch) {
                return false;
            }
        }
        return true;
    }

    /**
     * 定位 {@code $$} 公式块的末行。
     *
     * <p>三种写法都要支持：</p>
     * <ul>
     *   <li>单行闭合：{@code $$E=mc^2$$}</li>
     *   <li>跨行闭合：起始行只有 {@code $$}，之后某行出现 {@code $$}</li>
     *   <li>未闭合：返回 {@code -1}，调用方退回去按普通段落处理。
     *       直接把后文全部吃成公式很容易因一个笔误吞掉整篇内容。</li>
     * </ul>
     */
    private static int mathBlockEnd(List<String> lines, int start, String restAfterOpen) {
        // 起始行内就有收尾的 $$，说明单行写完
        String trimmed = restAfterOpen == null ? "" : restAfterOpen;
        if (trimmed.contains("$$")) {
            return start;
        }
        for (int j = start + 1; j < lines.size(); j++) {
            if (lines.get(j).contains("$$")) {
                return j;
            }
        }
        return -1;
    }

    private static boolean isTableStart(List<String> lines, int i) {
        if (i + 1 >= lines.size()) {
            return false;
        }
        String head = lines.get(i);
        String delim = lines.get(i + 1);
        if (!head.contains("|") || isBlank(delim)) {
            return false;
        }
        if (!TABLE_DELIM.matcher(delim).matches()) {
            return false;
        }
        return countPipes(head) == countPipes(delim) || (countPipes(head) > 0 && countPipes(delim) > 0);
    }

    private static int countPipes(String s) {
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '|') {
                count++;
            }
        }
        return count;
    }

    /** 解析表格分隔行的对齐方式。 */
    public static List<String> alignments(String delimiterLine) {
        List<String> result = new ArrayList<>();
        String s = delimiterLine.trim();
        if (s.startsWith("|")) {
            s = s.substring(1);
        }
        if (s.endsWith("|")) {
            s = s.substring(0, s.length() - 1);
        }
        for (String cell : s.split("\\|", -1)) {
            String c = cell.trim();
            boolean left = c.startsWith(":");
            boolean right = c.endsWith(":");
            if (left && right) {
                result.add("center");
            } else if (right) {
                result.add("right");
            } else if (left) {
                result.add("left");
            } else {
                result.add("none");
            }
        }
        return result;
    }

    private static MarkdownBlock listBlockAt(List<String> lines, int i) {
        String line = lines.get(i);
        Matcher bullet = BULLET.matcher(line);
        Matcher ordered = ORDERED.matcher(line);
        boolean isBullet = bullet.matches();
        boolean isOrdered = !isBullet && ordered.matches();
        if (!isBullet && !isOrdered) {
            return null;
        }
        String indent = isBullet ? bullet.group(1) : ordered.group(1);
        String marker = isBullet ? bullet.group(2) : ordered.group(2) + ordered.group(3);
        String content = isBullet ? bullet.group(4) : ordered.group(5);

        boolean checked = false;
        MarkdownBlock.Type type = isBullet ? MarkdownBlock.Type.BULLET_ITEM : MarkdownBlock.Type.ORDERED_ITEM;
        Matcher task = TASK.matcher(content);
        if (isBullet && task.matches()) {
            type = MarkdownBlock.Type.TASK_ITEM;
            checked = !task.group(1).equals(" ");
        }

        int continuationIndent = indent.length() + 2;
        int j = i;
        while (j + 1 < lines.size()) {
            String next = lines.get(j + 1);
            if (isBlank(next)) {
                break;
            }
            // 下一行本身是列表项（含嵌套层级的列表项）时另起一块，
            // 否则嵌套列表会被并进上一项，当成续行拼成一行。
            if (BULLET.matcher(next).matches() || ORDERED.matcher(next).matches()) {
                break;
            }
            if (indentOf(next) < continuationIndent) {
                break;
            }
            j++;
        }
        return MarkdownBlock.listItem(type, i, j, marker, checked);
    }

    private static int indentOf(String line) {
        int count = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == ' ') {
                count++;
            } else if (c == '\t') {
                count += 4;
            } else {
                break;
            }
        }
        return count;
    }

    /** 判断某一行是否会开启一个新块（用于段落续行的终止条件）。 */
    private static boolean startsBlock(List<String> lines, int index) {
        String line = lines.get(index);
        if (isBlank(line)) {
            return true;
        }
        if (FENCE.matcher(line).matches() || HR.matcher(line).matches()
                || ATX.matcher(line).matches() || QUOTE.matcher(line).matches()
                || IMAGE_LINE.matcher(line).matches() || SETEXT.matcher(line).matches()) {
            return true;
        }
        if (BULLET.matcher(line).matches() || ORDERED.matcher(line).matches()) {
            return true;
        }
        if (HTML_START.matcher(line).matches()) {
            return true;
        }
        return isTableStart(lines, index);
    }

    public static boolean isBlank(String line) {
        return line == null || line.trim().isEmpty();
    }
}
