package com.ggx.markbook.editor.wysiwyg;

import javafx.scene.text.Font;
import javafx.scene.text.FontPosture;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.transform.Shear;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 行内字体支持：中文回退、粗体与斜体。
 *
 * <p>JavaFX 的字体回退有两个坑：</p>
 * <ul>
 *   <li>用户设置了拉丁字体（例如 Fira Code）时，中文会回退到系统 CJK 字体，
 *       但回退出来的字形不会继承请求的 Bold 字重，导致中文加粗无效；</li>
 *   <li>常见 CJK 字体（Noto Sans CJK SC 等）没有 Italic 字形，JavaFX 不会
 *       合成倾斜，请求斜体后仍然返回 Regular。</li>
 * </ul>
 *
 * <p>这里在渲染层做两件事：文本含中文且首选字体不覆盖中文时，显式切换到
 * 可覆盖中文的字体；字体没有斜体字形时，对文本节点加一个绕基线的剪切变换
 * 模拟倾斜。</p>
 */
final class InlineFonts {

    /** 合成斜体的剪切系数：负值让文字顶部向右倾斜。 */
    private static final double OBLIQUE_SHEAR = -0.2;

    private static final Map<String, java.awt.Font> AWT_FONTS = new ConcurrentHashMap<>();

    private static final List<String> CJK_SANS = List.of(
            "Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC",
            "Microsoft YaHei", "PingFang SC", "WenQuanYi Micro Hei",
            "Droid Sans Fallback", "SansSerif");

    private static final List<String> CJK_MONO = List.of(
            "Noto Sans Mono CJK SC", "Noto Sans CJK SC",
            "Source Han Sans SC", "Microsoft YaHei", "PingFang SC", "Monospaced");

    private InlineFonts() {
    }

    /** 文本是否包含中文/日文假名/全角标点。 */
    static boolean containsCjk(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (cp >= 0x3000 && cp <= 0x30FF) {
                return true;
            }
            if (cp >= 0x3400 && cp <= 0x9FFF) {
                return true;
            }
            if (cp >= 0xF900 && cp <= 0xFAFF) {
                return true;
            }
            if (cp >= 0xFF00 && cp <= 0xFFEF) {
                return true;
            }
        }
        return false;
    }

    /** 字体族本身是否能显示整段文本（用 AWT 的覆盖检测，按字体族缓存）。 */
    static boolean covers(String family, String text) {
        if (family == null || family.isBlank()) {
            return false;
        }
        try {
            java.awt.Font awt = AWT_FONTS.computeIfAbsent(family,
                    name -> new java.awt.Font(name, java.awt.Font.PLAIN, 12));
            // AWT 不认识字体族时会回退到 Dialog，看起来能显示中文但实际不是该字体
            if (!awt.getFamily().equalsIgnoreCase(family)) {
                return false;
            }
            return awt.canDisplayUpTo(text) == -1;
        } catch (Throwable ex) {
            // AWT 不可用时不改变现有行为
            return true;
        }
    }

    /**
     * 返回能覆盖这段文本的字体族。
     *
     * <p>没有中文时保持首选字体；含中文且首选字体覆盖不了时，换成系统里
     * 可用的 CJK 字体，这样粗体字重才会真正落到中文字形上。</p>
     */
    static String ensureCoverage(String preferred, String text, boolean mono) {
        if (preferred == null || preferred.isBlank()) {
            return preferred;
        }
        if (!containsCjk(text) || covers(preferred, text)) {
            return preferred;
        }
        List<String> installed = Font.getFamilies();
        List<String> candidates = mono ? CJK_MONO : CJK_SANS;
        for (String candidate : candidates) {
            if (installed.contains(candidate) && covers(candidate, text)) {
                return candidate;
            }
        }
        for (String candidate : candidates) {
            if (installed.contains(candidate)) {
                return candidate;
            }
        }
        return preferred;
    }

    /** 字体本身是否带斜体/倾斜字形。 */
    static boolean hasItalic(Font font) {
        String style = font == null ? null : font.getStyle();
        if (style == null) {
            return false;
        }
        String lower = style.toLowerCase();
        return lower.contains("italic") || lower.contains("oblique");
    }

    static boolean isBold(Font font) {
        String style = font == null ? null : font.getStyle();
        return style != null && style.toLowerCase().contains("bold");
    }

    /**
     * 字体没有斜体字形时，用剪切变换模拟倾斜。
     *
     * <p>以文本基线为轴：{@code shx < 0} 会让基线上方的笔画向右偏移。
     * 同一节点只挂一次 Shear，避免每次布局重复叠加。</p>
     */
    static void applyOblique(Text node, boolean wantItalic) {
        if (node == null) {
            return;
        }
        boolean present = node.getTransforms().stream().anyMatch(t -> t instanceof Shear);
        boolean apply = wantItalic && !hasItalic(node.getFont());
        if (apply && !present) {
            node.getTransforms().add(new Shear(OBLIQUE_SHEAR, 0, 0, node.getBaselineOffset()));
        } else if (!apply && present) {
            node.getTransforms().removeIf(t -> t instanceof Shear);
        }
    }

    /** 等宽首选字体：与静态渲染器的候选顺序保持一致。 */
    static String monoFamily() {
        List<String> installed = Font.getFamilies();
        for (String candidate : List.of("Consolas", "DejaVu Sans Mono", "Lucida Console", "Monospaced")) {
            if (installed.contains(candidate)) {
                return candidate;
            }
        }
        return "Monospaced";
    }

    /** 按需构造带字重/字形/字号的字体。 */
    static Font styledFont(String family, boolean bold, boolean italic, double size) {
        FontWeight weight = bold ? FontWeight.BOLD : FontWeight.NORMAL;
        FontPosture posture = italic ? FontPosture.ITALIC : FontPosture.REGULAR;
        return Font.font(family, weight, posture, size);
    }
}
