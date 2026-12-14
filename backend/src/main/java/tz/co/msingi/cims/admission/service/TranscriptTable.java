package tz.co.msingi.cims.admission.service;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * b366: a transcript printed as a ruled table (Code | Course Title | Unit | Grade | Points), read cell by cell. Read as a page, OCR
 * runs a row's cells together across the wide empty space after the course title and reads the scanner's streaks there as letters, so
 * the grades come out as noise. Here the table's ruled lines give its rows and columns; each cell's ink is cut out and the cells laid
 * side by side with clear space between them, and read once; each word goes back to the cell it came from; the header row says which
 * column is the code, the title, the credits, the grade and the points.
 */
final class TranscriptTable {

    private TranscriptTable() {
    }

    private static final int INK = 140;
    private static final int GAP = 120;
    private static final Pattern GRADE = Pattern.compile("(?<![A-Za-z])(A|B\\+|B|C\\+|C|D|F)(?![a-z]{2})");

    /** A cell: its ink's box on the page and the column it sits in (between ruled lines). */
    private record Cell(int top, int bottom, int left, int right, int colLeft, int colRight) {
    }

    /**
     * The modules in the ruled tables of a page; empty when the page has no such table with a header that names a grade column. The OCR
     * of the laid-out cells is done by {@code ocr} (an image and the page segmentation mode, returning Tesseract's TSV).
     */
    static List<OtherAwardReading.ModuleRow> read(BufferedImage page, BiFunction<BufferedImage, String, String> ocr) {
        int w = page.getWidth(), h = page.getHeight();
        boolean[][] ink = new boolean[h][w];
        int[][] gray = new int[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = page.getRGB(x, y);
                int v = (((p >> 16) & 0xff) * 30 + ((p >> 8) & 0xff) * 59 + (p & 0xff) * 11) / 100;
                gray[y][x] = v;
                ink[y][x] = v < INK;
            }
        }
        List<int[]> hlines = group(rows(ink, w, h, (int) (w * 0.25)));
        if (hlines.size() < 4) return List.of();

        List<List<Cell>> rows = new ArrayList<>();
        for (int i = 0; i + 1 < hlines.size(); i++) {
            int top = hlines.get(i)[1] + 1, bottom = hlines.get(i + 1)[0] - 1;
            if (bottom - top < 15 || bottom - top > 200) continue;
            // the ruled lines down this row: thin columns of ink across (nearly) all of it; a photo or a shaded block is not a line
            List<Integer> down = new ArrayList<>();
            for (int x = 0; x < w; x++) {
                int n = 0;
                for (int y = top; y <= bottom; y++) if (ink[y][x]) n++;
                if (n >= (bottom - top + 1) * 0.8) down.add(x);
            }
            List<int[]> edges = new ArrayList<>();
            for (int[] v : group(down)) if (v[1] - v[0] <= 14) edges.add(v);
            if (edges.size() < 3) continue;
            List<Cell> cells = new ArrayList<>();
            for (int k = 0; k + 1 < edges.size(); k++) {
                int l = edges.get(k)[1] + 6, r = edges.get(k + 1)[0] - 6;
                if (r - l < 8) continue;
                Cell c = trim(ink, top + 2, bottom - 2, l, r);
                if (c != null) cells.add(c);
            }
            if (!cells.isEmpty()) rows.add(cells);
        }
        if (rows.size() < 3) return List.of();

        // the cells laid out row by row, each row's cells side by side with clear space between them, twice the size
        int lineH = 0, width = 0;
        for (List<Cell> r : rows) {
            int rw = 0;
            for (Cell c : r) {
                lineH = Math.max(lineH, c.bottom() - c.top());
                rw += c.right() - c.left() + GAP;
            }
            width = Math.max(width, rw);
        }
        lineH += 24;
        int scale = 2;
        BufferedImage sheet = new BufferedImage((width + 20) * scale, (lineH * rows.size() + 20) * scale, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = sheet.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        List<List<int[]>> spans = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            int x = 10;
            List<int[]> sp = new ArrayList<>();
            for (Cell c : rows.get(i)) {
                int cw = c.right() - c.left(), ch = c.bottom() - c.top();
                BufferedImage crop = new BufferedImage(cw, ch, BufferedImage.TYPE_BYTE_GRAY);
                for (int yy = 0; yy < ch; yy++) {
                    for (int xx = 0; xx < cw; xx++) {
                        int v = gray[c.top() + yy][c.left() + xx];
                        // the paper's tone and the scanner's faint streaks go white; the print stays
                        v = v > 175 ? 255 : v;
                        crop.getRaster().setSample(xx, yy, 0, v);
                    }
                }
                g.drawImage(crop, x * scale, (10 + i * lineH) * scale, cw * scale, ch * scale, null);
                sp.add(new int[]{x, x + cw});
                x += cw + GAP;
            }
            spans.add(sp);
        }
        g.dispose();

        // each word back to its cell
        List<List<StringBuilder>> text = new ArrayList<>();
        for (List<int[]> sp : spans) {
            List<StringBuilder> t = new ArrayList<>();
            for (int k = 0; k < sp.size(); k++) t.add(new StringBuilder());
            text.add(t);
        }
        String tsv = ocr.apply(sheet, "6");
        for (String line : tsv.split("\\R")) {
            String[] f = line.split("\t");
            if (f.length < 12 || !f[0].equals("5")) continue;
            String word = f[11].trim();
            if (word.isEmpty()) continue;
            double wordLeft = Integer.parseInt(f[6]) / (double) scale, wordWidth = Integer.parseInt(f[8]) / (double) scale;
            double cy = (Integer.parseInt(f[7]) + Integer.parseInt(f[9]) / 2.0) / scale;
            int r = (int) Math.floor((cy - 10) / lineH);
            if (r < 0 || r >= spans.size()) continue;
            List<int[]> sp = spans.get(r);
            // a word read across two cells (SWT04101_-Basics) is cut where the cells part, letter by letter
            StringBuilder[] parts = new StringBuilder[sp.size()];
            for (int ch = 0; ch < word.length(); ch++) {
                double at = wordLeft + wordWidth * (ch + 0.5) / word.length();
                for (int k = 0; k < sp.size(); k++) {
                    if (at >= sp.get(k)[0] - GAP / 4.0 && at <= sp.get(k)[1] + GAP / 4.0) {
                        if (parts[k] == null) parts[k] = new StringBuilder();
                        parts[k].append(word.charAt(ch));
                        break;
                    }
                }
            }
            for (int k = 0; k < sp.size(); k++) {
                if (parts[k] == null || parts[k].toString().replaceAll("[^A-Za-z0-9]", "").isEmpty() && parts[k].length() < 2) continue;
                StringBuilder b = text.get(r).get(k);
                if (!b.isEmpty()) b.append(' ');
                b.append(parts[k]);
            }
        }

        // the header: which column is which
        int header = -1;
        int[] code = null, title = null, credits = null, grade = null, points = null;
        for (int i = 0; i < rows.size() && header < 0; i++) {
            List<StringBuilder> t = text.get(i);
            int[] cCode = null, cTitle = null, cCred = null, cGrade = null, cPts = null;
            for (int k = 0; k < t.size(); k++) {
                String s = t.get(k).toString().toLowerCase(Locale.ROOT);
                Cell c = rows.get(i).get(k);
                int[] col = {c.colLeft(), c.colRight()};
                boolean pointWord = s.contains("point") || s.contains("pts") || Arrays.stream(s.split("[^a-z]+")).anyMatch(word -> word.length() >= 5 && OtherAwardReading.distance(word, "points") <= 2);
                if (s.contains("grade") && !pointWord && cGrade == null) cGrade = col;
                else if (pointWord && cPts == null) cPts = col;
                else if (s.matches(".*\\b(code|course\\s*code|module\\s*code)\\b.*") && cCode == null) cCode = col;
                else if (s.matches(".*(title|course|module|subject|name).*") && cTitle == null) cTitle = col;
                else if (s.matches(".*(unit|credit|hour|cr\\.?)\\b.*") && cCred == null) cCred = col;
            }
            if (cGrade != null && (cTitle != null || cCode != null)) {
                header = i;
                code = cCode;
                title = cTitle;
                credits = cCred;
                grade = cGrade;
                points = cPts;
            }
        }
        if (header < 0) return List.of();

        List<OtherAwardReading.ModuleRow> out = new ArrayList<>();
        for (int i = header + 1; i < rows.size(); i++) {
            String cCode = "", cTitle = "", cCred = "", cGrade = "", cPts = "";
            for (int k = 0; k < rows.get(i).size(); k++) {
                Cell c = rows.get(i).get(k);
                String s = text.get(i).get(k).toString().trim();
                if (in(c, code)) cCode = (cCode + " " + s).trim();
                else if (in(c, title)) cTitle = (cTitle + " " + s).trim();
                else if (in(c, credits)) cCred = s;
                else if (in(c, grade)) cGrade = s;
                else if (in(c, points)) cPts = s;
                else if (title == null && cTitle.isEmpty() && s.matches(".*[a-z]{3}.*")) cTitle = s;
            }
            if ((cCode + " " + cTitle).toLowerCase(Locale.ROOT).matches(".*\\b(total|gpa|average)\\b.*")) break;
            String name = words(cTitle);
            if (name.replaceAll("[^A-Za-z]", "").length() < 3) continue;
            String raw = cCode.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
            String moduleCode = raw.matches("[A-Z0-9]{4,12}") && raw.matches(".*\\d.*") && raw.matches("^[A-Z].*") ? raw : null;
            Integer cr = null;
            Matcher n = Pattern.compile("\\d{1,2}").matcher(cCred);
            if (n.find()) {
                int v = Integer.parseInt(n.group());
                if (v > 0 && v <= 60) cr = v;
            }
            String gr = null;
            Matcher gm = GRADE.matcher(cGrade.replaceAll("[0-9]", " "));
            if (gm.find()) gr = gm.group(1);
            Integer gp = null;
            if (!cPts.isBlank()) {
                Matcher pm = Pattern.compile("(\\d{1,3})(?:[.,](\\d))?").matcher(cPts);
                if (pm.find()) {
                    double p = Double.parseDouble(pm.group(1) + (pm.group(2) == null ? "" : "." + pm.group(2)));
                    // "3.0" read without its point is 30 (or 39): taken as 3.x when that is the one that fits
                    double[] tries = pm.group(2) == null && pm.group(1).length() >= 2 ? new double[]{p, Math.floor(p / 10)} : new double[]{p};
                    for (double t : tries) {
                        double per = cr == null ? t : t / cr;
                        if (per >= 0 && per <= 5 && Math.abs(per - Math.round(per)) < 0.05) {
                            gp = (int) Math.round(per);
                            break;
                        }
                    }
                }
            }
            out.add(new OtherAwardReading.ModuleRow(moduleCode, OtherAwardReading.titleOf(name), cr, gr, gp));
            if (out.size() >= 40) break;
        }
        // a grade lost in its cell is the grade the other rows give for the same points (B is 3 here, so 4 is A)
        java.util.Map<Integer, String> byPoints = new java.util.HashMap<>();
        java.util.Set<Integer> mixed = new java.util.HashSet<>();
        for (OtherAwardReading.ModuleRow r : out) {
            if (r.grade() == null || r.gradePoint() == null) continue;
            String had = byPoints.putIfAbsent(r.gradePoint(), r.grade());
            if (had != null && !had.equals(r.grade())) mixed.add(r.gradePoint());
        }
        for (int i = 0; i < out.size(); i++) {
            OtherAwardReading.ModuleRow r = out.get(i);
            String found = r.gradePoint() == null || mixed.contains(r.gradePoint()) ? null : byPoints.get(r.gradePoint());
            if (r.grade() == null && found == null && r.gradePoint() != null && !byPoints.isEmpty()) {
                // the scale the other rows use: B at 3 is the 5-point A..F ladder read from A=4 or A=5
                for (var e : byPoints.entrySet()) {
                    int top = e.getKey() + "ABCDEF".indexOf(e.getValue().charAt(0));
                    int idx = top - r.gradePoint();
                    if (idx >= 0 && idx < 6 && "ABCDEF".charAt(idx) != 'E') found = String.valueOf("ABCDEF".charAt(idx));
                    break;
                }
            }
            // the grade is what is kept; the points were only the way to it
            out.set(i, new OtherAwardReading.ModuleRow(r.code(), r.name(), r.credits(), r.grade() != null ? r.grade() : found, r.grade() != null || found != null ? null : r.gradePoint()));
        }
        return out;
    }

    /** A course title's words, those OCR ran together put apart again ("BasicsofSocialWork": Basics of Social Work). */
    static String words(String s) {
        String t = s.replaceAll("[^A-Za-z0-9,&()' -]", " ")
                .replaceAll("(?<=[a-z])(?=[A-Z])", " ")
                .replaceAll("\\s+", " ").trim();
        // a small word run onto the end of the word before it ("Basicsof", "Genderin", "Practicein")
        StringBuilder b = new StringBuilder();
        for (String w : t.split(" ")) {
            String x = w;
            Matcher m = Pattern.compile("^([A-Za-z]{4,}?)(of|in|and|for|to|with)$").matcher(w);
            if (m.matches() && !w.equalsIgnoreCase("within") && OtherAwardReading.moduleWord(m.group(1)) != null) x = m.group(1) + " " + m.group(2);
            if (!b.isEmpty()) b.append(' ');
            StringBuilder fixed = new StringBuilder();
            for (String part : x.split(" ")) fixed.append(fixed.isEmpty() ? "" : " ").append(OtherAwardReading.fixWord(part));
            b.append(fixed);
        }
        return b.toString().replaceAll("^[^A-Za-z]+|[^A-Za-z)]+$", "").trim();
    }

    private static boolean in(Cell c, int[] col) {
        if (col == null) return false;
        int overlap = Math.min(c.colRight(), col[1]) - Math.max(c.colLeft(), col[0]);
        return overlap > (c.colRight() - c.colLeft()) / 2;
    }

    private static Cell trim(boolean[][] ink, int top, int bottom, int left, int right) {
        int l = -1, r = -1, t = -1, b = -1;
        for (int x = left; x <= right; x++) {
            int n = 0;
            for (int y = top; y <= bottom; y++) if (ink[y][x]) n++;
            if (n >= 2) {
                if (l < 0) l = x;
                r = x;
            }
        }
        if (l < 0) return null;
        for (int y = top; y <= bottom; y++) {
            boolean any = false;
            for (int x = l; x <= r && !any; x++) any = ink[y][x];
            if (any) {
                if (t < 0) t = y;
                b = y;
            }
        }
        if (t < 0 || (r - l + 1) * (b - t + 1) < 40) return null;
        return new Cell(t, b + 1, l, r + 1, left, right);
    }

    /** Rows with a run of ink longer than {@code min}: ruled horizontal lines. */
    private static List<Integer> rows(boolean[][] ink, int w, int h, int min) {
        List<Integer> out = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            int run = 0;
            for (int x = 0; x < w; x++) {
                run = ink[y][x] ? run + 1 : 0;
                if (run > min) {
                    out.add(y);
                    break;
                }
            }
        }
        return out;
    }

    private static List<int[]> group(List<Integer> v) {
        List<int[]> out = new ArrayList<>();
        for (int x : v) {
            if (!out.isEmpty() && x - out.get(out.size() - 1)[1] <= 3) out.get(out.size() - 1)[1] = x;
            else out.add(new int[]{x, x});
        }
        return out;
    }
}
