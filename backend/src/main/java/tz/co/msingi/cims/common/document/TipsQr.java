package tz.co.msingi.cims.common.document;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.ReaderException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * b189: a Lipa kwa Simu merchant QR (TIPS, the Bank of Tanzania's instant payment system; EMVCo merchant-presented format). It is read
 * from a picture of the QR (a phone photo is fine), checked (its CRC) and redrawn cleanly on invoices and pay pages, so payers on every
 * mobile network and bank app can scan it.
 */
public final class TipsQr {

    private TipsQr() {
    }

    /** The merchant in a QR: the Lipa namba (merchant ID), the name and town as registered with TIPS. */
    public record Merchant(String payload, String lipaNamba, String name, String city) {
    }

    /** Reads the QR in a picture; tries the picture as it is, then larger (a photo taken from a screen needs it). */
    public static Optional<String> read(byte[] image) {
        BufferedImage img;
        try {
            img = ImageIO.read(new ByteArrayInputStream(image));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
        if (img == null) return Optional.empty();
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.QR_CODE));
        for (double scale : new double[]{1, 2, 3, 0.5}) {
            BufferedImage x = scale == 1 ? img : scaled(img, scale);
            if (x.getWidth() > 5000 || x.getHeight() > 5000) continue;
            try {
                return Optional.of(new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(luminance(x))), hints).getText());
            } catch (ReaderException ignored) {
                // try the next size
            }
        }
        return Optional.empty();
    }

    /** The merchant of a TIPS QR, when the text is one (EMVCo format, TIPS account information, a correct CRC). */
    public static Optional<Merchant> parse(String payload) {
        if (payload == null) return Optional.empty();
        String p = payload.trim();
        if (!p.startsWith("000201") || p.length() < 30 || !crcOk(p)) return Optional.empty();
        Map<String, String> top = tlv(p);
        if (top == null) return Optional.empty();
        String id = null;
        for (int t = 26; t <= 51 && id == null; t++) {
            String acc = top.get(String.format("%02d", t));
            if (acc == null) continue;
            Map<String, String> sub = tlv(acc);
            if (sub != null && sub.getOrDefault("00", "").toLowerCase().contains("tips")) id = sub.get("02");
        }
        if (id == null) return Optional.empty();
        return Optional.of(new Merchant(p, id, top.get("59"), top.get("60")));
    }

    static boolean crcOk(String p) {
        int i = p.lastIndexOf("6304");
        if (i < 0 || i + 8 != p.length()) return false;
        return String.format("%04X", crc16(p.substring(0, i + 4))).equalsIgnoreCase(p.substring(i + 4));
    }

    /** CRC-16/CCITT-FALSE, as EMVCo QR codes use. */
    static int crc16(String s) {
        int crc = 0xFFFF;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            crc ^= (b & 0xFF) << 8;
            for (int k = 0; k < 8; k++) crc = (crc & 0x8000) != 0 ? ((crc << 1) ^ 0x1021) & 0xFFFF : (crc << 1) & 0xFFFF;
        }
        return crc;
    }

    private static Map<String, String> tlv(String s) {
        Map<String, String> out = new LinkedHashMap<>();
        int i = 0;
        while (i < s.length()) {
            if (i + 4 > s.length()) return null;
            String tag = s.substring(i, i + 2);
            int len;
            try {
                len = Integer.parseInt(s.substring(i + 2, i + 4));
            } catch (NumberFormatException e) {
                return null;
            }
            if (i + 4 + len > s.length()) return null;
            out.put(tag, s.substring(i + 4, i + 4 + len));
            i += 4 + len;
        }
        return out;
    }

    /** The picture's pixels for the reader (zxing core only: the javase module is a test dependency). */
    private static RGBLuminanceSource luminance(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        return new RGBLuminanceSource(w, h, img.getRGB(0, 0, w, h, null, 0, w));
    }

    private static BufferedImage scaled(BufferedImage img, double f) {
        int w = (int) Math.round(img.getWidth() * f), h = (int) Math.round(img.getHeight() * f);
        BufferedImage out = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        return out;
    }
}
