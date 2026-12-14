package com.ggx.markbook.editor.wysiwyg;

import javafx.scene.image.Image;
import org.scilab.forge.jlatexmath.TeXFormula;
import org.scilab.forge.jlatexmath.TeXIcon;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把 LaTeX 公式渲染成图片，供只看不编辑的视图与 HTML 导出使用。
 *
 * <p>用 jlatexmath 在本地绘制（纯 Java + AWT），不依赖 WebView、JS 或网络，
 * 与本项目“预览不再走 WebView”的方向一致。</p>
 *
 * <p>公式语法错误不会让编辑器崩掉：{@link #render} 返回 {@code null}，
 * 调用方退回显示原始 LaTeX 文本。缓存按“公式 + 字号 + 配色”复用，
 * 滚动和重绘时不会反复解析同一串 LaTeX。</p>
 */
public final class MathRenderer {

    /** 公式文字颜色，与正文配色一致。 */
    private static final Color DEFAULT_COLOR = new Color(0x1f, 0x23, 0x28);

    /** 缓存上限：公式通常很少，留一点余量即可避免内存无谓增长。 */
    private static final int CACHE_LIMIT = 256;

    private static final Map<String, Image> IMAGE_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Image> eldest) {
                    return size() > CACHE_LIMIT;
                }
            };

    private static final Map<String, String> BASE64_CACHE =
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > CACHE_LIMIT;
                }
            };

    private MathRenderer() {
    }

    /**
     * 渲染公式。
     *
     * @param latex    LaTeX 源码，不含 {@code $} 定界符
     * @param fontSize 字号，与正文同号时视觉最协调
     * @return 渲染结果；语法错误或空公式返回 {@code null}
     */
    public static Image render(String latex, double fontSize) {
        return render(latex, fontSize, DEFAULT_COLOR);
    }

    public static Image render(String latex, double fontSize, Color color) {
        if (latex == null || latex.isBlank()) {
            return null;
        }
        String key = cacheKey(latex, fontSize, color);
        synchronized (IMAGE_CACHE) {
            Image cached = IMAGE_CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }
        byte[] png = rasterize(latex, fontSize, color);
        if (png == null) {
            return null;
        }
        Image image = new Image(new ByteArrayInputStream(png));
        if (image.isError() || image.getWidth() <= 0) {
            return null;
        }
        synchronized (IMAGE_CACHE) {
            IMAGE_CACHE.put(key, image);
        }
        return image;
    }

    /**
     * 渲染成 data URI，供 HTML 导出内嵌。
     *
     * <p>用内嵌 PNG 而不是 MathJax/KaTeX：产物脱离网络也能正确显示，
     * 不需要附带任何脚本。</p>
     *
     * @return {@code data:image/png;base64,...}；失败返回 {@code null}
     */
    public static String dataUri(String latex, double fontSize) {
        if (latex == null || latex.isBlank()) {
            return null;
        }
        String key = "uri|" + cacheKey(latex, fontSize, DEFAULT_COLOR);
        synchronized (BASE64_CACHE) {
            String cached = BASE64_CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }
        byte[] png = rasterize(latex, fontSize, DEFAULT_COLOR);
        if (png == null) {
            return null;
        }
        String uri = "data:image/png;base64,"
                + java.util.Base64.getEncoder().encodeToString(png);
        synchronized (BASE64_CACHE) {
            BASE64_CACHE.put(key, uri);
        }
        return uri;
    }

    /** 公式是否可渲染；用于测试与错误提示。 */
    public static boolean isValid(String latex) {
        if (latex == null || latex.isBlank()) {
            return false;
        }
        try {
            new TeXFormula(latex);
            return true;
        } catch (Throwable ex) {
            return false;
        }
    }

    private static byte[] rasterize(String latex, double fontSize, Color color) {
        try {
            TeXFormula formula = new TeXFormula(latex);
            TeXIcon icon = formula.createTeXIcon(TeXFormula.SERIF, (float) Math.max(6, fontSize));
            icon.setForeground(color);
            icon.setInsets(new Insets(2, 2, 2, 2));

            int width = icon.getIconWidth();
            int height = icon.getIconHeight();
            if (width <= 0 || height <= 0 || width > 20000 || height > 4000) {
                return null;
            }
            // 透明底：贴到正文里不会出现白色方块
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                        java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                        java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                icon.paintIcon(null, g, 0, 0);
            } finally {
                g.dispose();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (Throwable ex) {
            // 公式写错（缺括号、未闭合环境、未知命令）时 jlatexmath 会抛
            // ParseException。这里一律视为“无法渲染”，由调用方退回原文显示。
            return null;
        }
    }

    private static String cacheKey(String latex, double fontSize, Color color) {
        return Math.round(fontSize * 100) + "|" + Integer.toHexString(color.getRGB()) + "|" + latex;
    }
}
