package tz.co.msingi.cims.platform.manual;

import tools.jackson.databind.JsonNode;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * b358: the manual's screenshots come from the demonstration college; each college's manual shows its own: where the screens show the
 * demonstration college (found once by tools/manual/find_marks.py, in manual/marks.json), its name, short name, logo, NACTVET
 * registration, phone and email are drawn in, and the demonstration's colour becomes the college's.
 */
final class ManualImages {

    /** The demonstration college's colours, which the screenshots were taken in. */
    static final Color DEMO_PRIMARY = new Color(0x1F, 0x4E, 0x8C);
    static final Color DEMO_ACCENT = new Color(0x12, 0x71, 0x5B);

    /** The college the screens are drawn for. Fields may be null (left as the screenshot has them). */
    record Brand(String name, String shortName, String regNo, String phone, String email, Color primary, Color accent, BufferedImage logo) {

        String initials() {
            if (shortName != null && !shortName.isBlank() && shortName.length() <= 4) return shortName.toUpperCase(Locale.ROOT);
            StringBuilder sb = new StringBuilder();
            for (String w : (name == null ? "" : name).split("\\s+")) {
                if (!w.isEmpty() && Character.isLetter(w.charAt(0)) && !w.matches("(?i)of|and|the|na|ya|wa|cha")) sb.append(w.charAt(0));
                if (sb.length() == 2) break;
            }
            return sb.toString().toUpperCase(Locale.ROOT);
        }
    }

    private static final Map<String, Font> FONTS = new ConcurrentHashMap<>();
    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    private ManualImages() {
    }

    /** The screenshot drawn for the college: JPEG bytes. */
    static byte[] draw(byte[] jpeg, JsonNode marks, Brand b) {
        try {
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(jpeg));
            if (src == null) return jpeg;
            BufferedImage img = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.drawImage(src, 0, 0, null);
            recolour(img, DEMO_PRIMARY, b.primary());
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            if (marks != null) for (JsonNode m : marks) mark(g, m, b);
            g.dispose();
            return jpeg(img);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void mark(Graphics2D g, JsonNode m, Brand b) {
        String kind = m.get("kind").asString();
        JsonNode box = m.get("box");
        int x = box.get(0).asInt(), y = box.get(1).asInt(), w = box.get(2).asInt(), h = box.get(3).asInt();
        Color bg = swap(colour(m.get("bg").asString()), b);
        Color ink = swap(colour(m.get("ink").asString()), b);
        if (kind.equals("BADGE")) {
            badge(g, x, y, w, h, bg, b);
            return;
        }
        String text = switch (kind) {
            case "NAME" -> b.name();
            case "SHORT" -> b.shortName();
            case "REG" -> b.regNo();
            case "PHONE" -> b.phone();
            case "EMAIL" -> b.email() == null || !b.email().contains("@") ? null
                    : m.get("text").asString().replaceAll("@.*", "") + b.email().substring(b.email().indexOf('@'));
            case "FOOTER" -> footer(b);
            default -> null;
        };
        if (text == null || text.isBlank()) return;
        Font font = font(m.path("weight").asString("Regular"));
        // the size that draws the screenshot's own text as tall as it is (for the footer: the name's)
        String original = m.get("text").asString();
        float inkHeight = m.has("size") ? m.get("size").floatValue() : h;
        Rectangle2D ref = new TextLayout(original, font.deriveFont(100f), FRC).getBounds();
        float size = (float) (100 * inkHeight / ref.getHeight());
        int room = Math.max(w, m.path("room").asInt(w));
        Font f = font.deriveFont(size);
        Rectangle2D nb = new TextLayout(text, f, FRC).getBounds();
        if (nb.getWidth() > room) {
            size = Math.max(size * 0.62f, (float) (size * room / nb.getWidth()));
            f = font.deriveFont(size);
            text = fit(text, f, room);
            nb = new TextLayout(text, f, FRC).getBounds();
        }
        // where the screenshot's text sat: its baseline, from the top of its ink
        Rectangle2D ob = new TextLayout(original, f, FRC).getBounds();
        double baseline = m.has("size") ? y + h - ob.getMaxY() : y - ob.getY();
        g.setColor(bg);
        g.fillRect(x - 2, y - 2, w + 4, h + 4);
        g.setColor(ink);
        g.setFont(f);
        g.drawString(text, (float) (x - nb.getX()), (float) baseline);
    }

    private static String footer(Brand b) {
        StringBuilder sb = new StringBuilder(b.name() == null ? "" : b.name());
        if (b.regNo() != null && !b.regNo().isBlank()) sb.append(" · NACTVET ").append(b.regNo());
        if (b.phone() != null && !b.phone().isBlank()) sb.append(" · ").append(b.phone());
        if (b.email() != null && !b.email().isBlank()) sb.append(" · ").append(b.email());
        return sb.toString();
    }

    /** The round mark: the college's logo, else its initials on its colour. */
    private static void badge(Graphics2D g, int x, int y, int w, int h, Color around, Brand b) {
        g.setColor(around);
        g.fillRect(x - 1, y - 1, w + 2, h + 2);
        if (b.logo() != null) {
            BufferedImage logo = b.logo();
            double s = Math.min(w / (double) logo.getWidth(), h / (double) logo.getHeight());
            int lw = (int) Math.round(logo.getWidth() * s), lh = (int) Math.round(logo.getHeight() * s);
            g.drawImage(smooth(logo, lw, lh), x + (w - lw) / 2, y + (h - lh) / 2, null);
            return;
        }
        g.setColor(b.primary() == null ? DEMO_PRIMARY : b.primary());
        g.fill(new Ellipse2D.Double(x, y, w, h));
        String t = b.initials();
        if (t.isEmpty()) return;
        Font f = font("Bold").deriveFont(h * (t.length() > 2 ? 0.27f : 0.36f));
        Rectangle2D tb = new TextLayout(t, f, FRC).getBounds();
        g.setColor(Color.WHITE);
        g.setFont(f);
        g.drawString(t, (float) (x + (w - tb.getWidth()) / 2 - tb.getX()), (float) (y + (h - tb.getHeight()) / 2 - tb.getY()));
    }

    /** A logo made smaller in steps, so it stays sharp. */
    private static BufferedImage smooth(BufferedImage src, int w, int h) {
        BufferedImage cur = src;
        int cw = src.getWidth(), ch = src.getHeight();
        do {
            cw = Math.max(w, cw / 2);
            ch = Math.max(h, ch / 2);
            BufferedImage next = new BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = next.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(cur, 0, 0, cw, ch, null);
            g.dispose();
            cur = next;
        } while (cw > w || ch > h);
        return cur;
    }

    private static String fit(String text, Font f, int room) {
        if (new TextLayout(text, f, FRC).getBounds().getWidth() <= room) return text;
        String t = text;
        while (t.length() > 4 && new TextLayout(t + "…", f, FRC).getBounds().getWidth() > room) t = t.substring(0, t.length() - 1);
        return t.stripTrailing() + "…";
    }

    /**
     * The demonstration's colour becomes the college's: pixels of its hue (buttons, links, tints, the shaded banner and the smoothed edges
     * of each) turn to the college's hue, with saturation and brightness changed in the same proportion; nearby hues fade out of the
     * change, so pictures do not get hard edges.
     */
    static void recolour(BufferedImage img, Color from, Color to) {
        if (to == null || to.equals(from)) return;
        float[] f = Color.RGBtoHSB(from.getRed(), from.getGreen(), from.getBlue(), null);
        float[] t = Color.RGBtoHSB(to.getRed(), to.getGreen(), to.getBlue(), null);
        float dHue = t[0] - f[0], sRatio = f[1] == 0 ? 1 : t[1] / f[1], bRatio = f[2] == 0 ? 1 : t[2] / f[2];
        int w = img.getWidth(), h = img.getHeight();
        int[] row = new int[w];
        float[] hsb = new float[3];
        for (int y = 0; y < h; y++) {
            img.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                Color.RGBtoHSB((p >> 16) & 0xff, (p >> 8) & 0xff, p & 0xff, hsb);
                if (hsb[1] < 0.06f) continue;
                float dh = Math.abs(hsb[0] - f[0]) * 360;
                if (dh > 180) dh = 360 - dh;
                if (dh >= 28) continue;
                float k = (dh <= 12 ? 1 : (28 - dh) / 16) * Math.min(1, (hsb[1] - 0.06f) / 0.12f);
                float hue = hsb[0] + dHue * k;
                float sat = Math.min(1, hsb[1] * (1 + (sRatio - 1) * k));
                // brightness: the college's colour as dark (or light) as the demonstration's was, tints keep their lightness
                float bri = Math.min(1, hsb[2] * (1 + (bRatio - 1) * k * Math.min(1, hsb[1] / Math.max(f[1], 0.01f))));
                row[x] = (p & 0xff000000) | (Color.HSBtoRGB(hue - (float) Math.floor(hue), sat, bri) & 0xffffff);
            }
            img.setRGB(0, y, w, 1, row, 0, w);
        }
    }

    private static int clamp(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }

    /** A colour found in the screenshot, made the college's when it was the demonstration's. */
    private static Color swap(Color c, Brand b) {
        if (b.primary() != null && near(c, DEMO_PRIMARY)) return b.primary();
        if (b.accent() != null && near(c, DEMO_ACCENT)) return b.accent();
        return c;
    }

    private static boolean near(Color a, Color b) {
        int dr = a.getRed() - b.getRed(), dg = a.getGreen() - b.getGreen(), db = a.getBlue() - b.getBlue();
        return dr * dr + dg * dg + db * db < 36 * 36;
    }

    static Color colour(String hex) {
        if (hex == null || !hex.matches("#[0-9A-Fa-f]{6}")) return null;
        return new Color(Integer.parseInt(hex.substring(1), 16));
    }

    private static Font font(String weight) {
        return FONTS.computeIfAbsent(weight, k -> {
            String file = switch (k) {
                case "Bold", "Medium", "SemiBold" -> k;
                default -> "Regular";
            };
            try (InputStream in = ManualImages.class.getResourceAsStream("/manual/fonts/Inter-" + file + ".otf")) {
                return Font.createFont(Font.TRUETYPE_FONT, in);
            } catch (Exception e) {
                return new Font(Font.SANS_SERIF, k.equals("Regular") ? Font.PLAIN : Font.BOLD, 12);
            }
        });
    }

    private static byte[] jpeg(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(0.86f);
        try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
            w.setOutput(ios);
            w.write(null, new IIOImage(img, null, null), p);
        } finally {
            w.dispose();
        }
        return out.toByteArray();
    }
}
