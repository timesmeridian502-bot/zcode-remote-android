import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

/**
 * 从一个源 PNG 生成 Android 自适应图标的各密度资源，并渲染启动器遮罩预览。
 *
 * 用法：java IconGen.java &lt;source.png&gt; &lt;res-dir&gt; &lt;preview-dir&gt;
 * 输出：res 下的各密度 mipmap 图标，以及预览目录下的圆形 / 圆角方形效果图。
 */
public class IconGen {

    static String SRC;
    static String RES;
    static String PREVIEW;

    // 108dp 画布；启动器裁掉四周各 18dp，可见区 72dp。
    // 字形占 108dp 画布的 33% ≈ 可见区 49%，与原图标 Z 占 tile 的比例一致。
    static final double FG_RATIO = 0.33;
    static final double LEGACY_RATIO = 0.50;
    static final int[] SIZES = {108, 162, 216, 324, 432};
    static final String[] DENS = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("usage: java IconGen.java <source.png> <res-dir> <preview-dir>");
            System.exit(2);
        }
        SRC = args[0];
        RES = args[1];
        PREVIEW = args[2];

        BufferedImage src = ImageIO.read(new File(SRC));
        if (src == null) {
            System.err.println("cannot read image: " + SRC);
            System.exit(1);
        }
        System.out.println("source: " + src.getWidth() + "x" + src.getHeight());

        // 1. 定位白色字形 bbox（亮像素）
        int minX = src.getWidth(), maxX = -1, minY = src.getHeight(), maxY = -1;
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                int argb = src.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
                if (a > 200 && r > 200 && g > 200 && b > 200) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        int cw = maxX - minX + 1, ch = maxY - minY + 1;
        System.out.printf("glyph bbox: %dx%d at (%d,%d)%n", cw, ch, minX, minY);

        // 2. 提取字形：亮度作 alpha，黑色背景转透明
        BufferedImage glyph = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                int argb = src.getRGB(minX + x, minY + y);
                int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
                int srcA = (argb >>> 24) & 0xFF;
                int lum = (int) (0.299 * r + 0.587 * g + 0.114 * b);
                int alpha;
                if (lum < 40) alpha = 0;
                else if (lum >= 245) alpha = 255;
                else alpha = (lum - 40) * 255 / 205;
                if (alpha < 0) alpha = 0;
                alpha = alpha * srcA / 255;
                glyph.setRGB(x, y, (alpha << 24) | 0x00FFFFFF);
            }
        }

        new File(PREVIEW).mkdirs();

        // 3. 各密度资源
        for (int i = 0; i < SIZES.length; i++) {
            int size = SIZES[i];
            File dir = new File(RES, "mipmap-" + DENS[i]);
            dir.mkdirs();

            // 自适应图标前景：字形居中于 108dp 画布
            BufferedImage fg = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = newGraphics(fg);
            int gw = (int) Math.round(size * FG_RATIO);
            int gh = (int) Math.round((double) gw * ch / cw);
            g.drawImage(glyph, (size - gw) / 2, (size - gh) / 2, gw, gh, null);
            g.dispose();
            ImageIO.write(fg, "png", new File(dir, "ic_launcher_fg.png"));
            ImageIO.write(fg, "png", new File(dir, "ic_launcher_mono.png"));

            // 旧式方形图标
            BufferedImage legacy = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D lg = newGraphics(legacy);
            lg.setColor(new Color(22, 22, 22));
            int r = (int) (size * 0.22), d = r * 2;
            lg.fill(new RoundRectangle2D.Double(0, 0, size, size, d, d));
            int lw = (int) Math.round(size * LEGACY_RATIO);
            int lh = (int) Math.round((double) lw * ch / cw);
            lg.drawImage(glyph, (size - lw) / 2, (size - lh) / 2, lw, lh, null);
            lg.dispose();
            ImageIO.write(legacy, "png", new File(dir, "ic_launcher.png"));

            System.out.printf("mipmap-%-8s canvas=%d  glyph=%dx%d%n", DENS[i], size, gw, gh);
        }

        // 4. 启动器预览：可见区 300px = 108dp 画布 2/3
        int visible = 300, canvas = 450;
        int off = (canvas - visible) / 2;
        BufferedImage circle = renderPreview(glyph, canvas, visible, off, true);
        BufferedImage square = renderPreview(glyph, canvas, visible, off, false);
        ImageIO.write(circle, "png", new File(PREVIEW, "icon_circle.png"));
        ImageIO.write(square, "png", new File(PREVIEW, "icon_squircle.png"));

        // 5. 并排对比（浅灰底，便于看清边缘）
        int pad = 36;
        int W = (visible + pad) * 2 + pad, H = visible + pad * 2;
        BufferedImage cmp = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D cg = newGraphics(cmp);
        cg.setColor(new Color(200, 200, 205));
        cg.fillRect(0, 0, W, H);
        cg.drawImage(circle, pad, pad, visible, visible, null);
        cg.drawImage(square, pad * 2 + visible, pad, visible, visible, null);
        cg.dispose();
        ImageIO.write(cmp, "png", new File(PREVIEW, "icon_compare.png"));

        // 6. 小尺寸实拍参考：桌面真实尺寸约 48~64dp
        int[] small = {44, 56, 72, 96};
        int sw = 0;
        for (int s : small) sw += s + 24;
        BufferedImage row = new BufferedImage(sw + 24, 96 + 48, BufferedImage.TYPE_INT_ARGB);
        Graphics2D rg = newGraphics(row);
        rg.setColor(new Color(200, 200, 205));
        rg.fillRect(0, 0, row.getWidth(), row.getHeight());
        int cx = 24;
        for (int s : small) {
            rg.drawImage(square, cx, 24 + (96 - s) / 2, s, s, null);
            cx += s + 24;
        }
        rg.dispose();
        ImageIO.write(row, "png", new File(PREVIEW, "icon_sizes.png"));

        System.out.println("preview -> " + PREVIEW);
        System.out.println("DONE");
    }

    static Graphics2D newGraphics(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }

    /** 按启动器真实行为渲染：108dp 画布铺满背景层 + 前景层，再裁成可见形状。 */
    static BufferedImage renderPreview(BufferedImage glyph, int canvas, int visible, int off, boolean isCircle) {
        BufferedImage full = new BufferedImage(canvas, canvas, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = newGraphics(full);
        g.setColor(new Color(22, 22, 22));
        g.fillRect(0, 0, canvas, canvas);
        int gw = (int) Math.round(canvas * FG_RATIO);
        int gh = (int) Math.round((double) gw * glyph.getHeight() / glyph.getWidth());
        g.drawImage(glyph, (canvas - gw) / 2, (canvas - gh) / 2, gw, gh, null);
        g.dispose();

        BufferedImage out = new BufferedImage(visible, visible, BufferedImage.TYPE_INT_ARGB);
        Graphics2D og = newGraphics(out);
        Shape mask;
        if (isCircle) {
            mask = new Ellipse2D.Double(0, 0, visible, visible);
        } else {
            double r = visible * 0.26;
            mask = new RoundRectangle2D.Double(0, 0, visible, visible, r * 2, r * 2);
        }
        og.setClip(mask);
        og.drawImage(full, 0, 0, visible, visible, off, off, off + visible, off + visible, null);
        og.dispose();
        return out;
    }
}
