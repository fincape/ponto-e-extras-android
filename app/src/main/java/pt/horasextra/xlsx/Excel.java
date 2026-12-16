package pt.horasextra.xlsx;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Motor Excel em Java puro (sem Android, sem dependências): corre igual no
 * telemóvel e num JVM normal, o que permite testá-lo com openpyxl.
 *
 * - Payload: formato de texto com linhas marcadas por uma letra e separadas
 *   por TAB (evita precisar de JSON no lado Java).
 * - Sheet/Xlsx: escrita de um .xlsx completo.
 * - Template: preenchimento de células de uma folha da empresa mantendo tudo o resto.
 */
public final class Excel {

    private Excel() { }

    public static final String MIME_XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    // ---------------------------------------------------------------
    // Payload
    // ---------------------------------------------------------------
    public static final class Row {
        public String date = "";
        public String type = "work";
        public String in = "";
        public String out = "";
        public String note = "";
        public int breakMin;
        public int workedMin;
        public int normalMin;
        public int overtimeMin;
        public double bonusEur;
    }

    public static final class Payload {
        public String month = "";
        public String label = "";
        public int targetMin = 540;
        public int thresholdMin = 210;
        public double bonusEur = 12.5;
        public int workedMin;
        public int normalMin;
        public int overtimeMin;
        public int bonusDays;
        public double bonusTotal;
        public final List<Row> rows = new ArrayList<Row>();

        public String targetLabel() { return hm(targetMin); }
        public String thresholdLabel() { return hm(thresholdMin); }

        public static String hm(int minutes) {
            int v = Math.max(0, minutes);
            return (v / 60) + "h" + String.format(Locale.ROOT, "%02d", v % 60);
        }
    }

    public static Payload parsePayload(String tsv) {
        Payload p = new Payload();
        if (tsv == null) { return p; }
        String[] lines = tsv.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (String line : lines) {
            if (line.isEmpty()) { continue; }
            String[] f = line.split("\t", -1);
            String tag = f[0];
            try {
                if ("M".equals(tag)) {
                    p.month = at(f, 1);
                } else if ("L".equals(tag)) {
                    p.label = at(f, 1);
                } else if ("S".equals(tag)) {
                    p.targetMin = i(at(f, 1), 540);
                    p.thresholdMin = i(at(f, 2), 210);
                    p.bonusEur = d(at(f, 3), 12.5);
                } else if ("T".equals(tag)) {
                    p.workedMin = i(at(f, 1), 0);
                    p.normalMin = i(at(f, 2), 0);
                    p.overtimeMin = i(at(f, 3), 0);
                    p.bonusDays = i(at(f, 4), 0);
                    p.bonusTotal = d(at(f, 5), 0);
                } else if ("D".equals(tag)) {
                    Row r = new Row();
                    r.date = at(f, 1);
                    r.type = at(f, 2);
                    r.in = at(f, 3);
                    r.out = at(f, 4);
                    r.breakMin = i(at(f, 5), 0);
                    r.workedMin = i(at(f, 6), 0);
                    r.normalMin = i(at(f, 7), 0);
                    r.overtimeMin = i(at(f, 8), 0);
                    r.bonusEur = d(at(f, 9), 0);
                    r.note = at(f, 10);
                    p.rows.add(r);
                }
            } catch (RuntimeException ignored) {
                // linha inválida: ignora-se em vez de rebentar a exportação
            }
        }
        return p;
    }

    private static String at(String[] a, int i) { return i < a.length ? a[i] : ""; }

    private static int i(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static double d(String s, double def) {
        if (s == null) { return def; }
        String t = s.trim().replace(',', '.');
        if (t.isEmpty()) { return def; }
        try { return Double.parseDouble(t); } catch (Exception e) { return def; }
    }

    public static String typeLabel(String type) {
        if ("vacation".equals(type)) { return "Férias"; }
        if ("sick".equals(type)) { return "Baixa"; }
        if ("holiday".equals(type)) { return "Feriado"; }
        if ("off".equals(type)) { return "Folga"; }
        return "Trabalho";
    }

    public static String weekdayPt(LocalDate d) {
        DayOfWeek w = d.getDayOfWeek();
        switch (w) {
            case MONDAY: return "segunda";
            case TUESDAY: return "terça";
            case WEDNESDAY: return "quarta";
            case THURSDAY: return "quinta";
            case FRIDAY: return "sexta";
            case SATURDAY: return "sábado";
            default: return "domingo";
        }
    }

    public static LocalDate parseDate(String s) {
        try { return LocalDate.parse(s); } catch (Exception e) { return null; }
    }

    // ---------------------------------------------------------------
    // Modelo da folha
    // ---------------------------------------------------------------
    public static final int S_TEXT = 0;
    public static final int S_HEADER = 1;
    public static final int S_DATE = 2;
    public static final int S_NUM = 3;
    public static final int S_TITLE = 4;
    public static final int S_SUB = 5;
    public static final int S_TOTAL = 6;
    public static final int S_TOTAL_NUM = 7;
    public static final int S_MONEY = 8;
    public static final int S_CENTER = 9;

    public static final class Cell {
        public String text;
        public Double number;
        public Long dateSerial;
        public int style;

        public static Cell t(String v, int style) {
            Cell c = new Cell();
            c.text = v;
            c.style = style;
            return c;
        }

        public static Cell n(double v, int style) {
            Cell c = new Cell();
            c.number = v;
            c.style = style;
            return c;
        }

        public static Cell date(LocalDate v, int style) {
            Cell c = new Cell();
            c.dateSerial = v == null ? null : v.toEpochDay() + 25569L;
            c.style = style;
            return c;
        }

        public static Cell empty(int style) {
            Cell c = new Cell();
            c.style = style;
            return c;
        }
    }

    public static final class RowData {
        public final List<Cell> cells = new ArrayList<Cell>();
        public Double height;

        public RowData(Double h) { height = h; }

        public RowData add(Cell c) { cells.add(c); return this; }
    }

    public static final class Sheet {
        public final String name;
        public final List<RowData> rows = new ArrayList<RowData>();
        public int[] widths;
        public int freezeRows;

        public Sheet(String name) { this.name = name; }

        public RowData row() {
            RowData r = new RowData(null);
            rows.add(r);
            return r;
        }

        public RowData row(double height) {
            RowData r = new RowData(height);
            rows.add(r);
            return r;
        }
    }

    // ---------------------------------------------------------------
    // Folha simples de horas
    // ---------------------------------------------------------------
    public static Sheet buildSimpleSheet(Payload p) {
        Sheet sh = new Sheet("Horas");
        sh.widths = new int[] { 12, 11, 12, 10, 10, 11, 9, 11, 34 };
        sh.freezeRows = 3;

        sh.row(26).add(Cell.t("Ponto e Extras — " + p.label, S_TITLE));
        sh.row(18).add(Cell.t(
                "Extra a partir de " + p.targetLabel() + " de presença/dia · jantar de " +
                        money(p.bonusEur) + " quando o extra chega a " + p.thresholdLabel(),
                S_SUB));

        RowData head = sh.row(22);
        head.add(Cell.t("Data", S_HEADER));
        head.add(Cell.t("Dia", S_HEADER));
        head.add(Cell.t("Tipo", S_HEADER));
        head.add(Cell.t("Entrada", S_HEADER));
        head.add(Cell.t("Saída", S_HEADER));
        head.add(Cell.t("Trabalhado", S_HEADER));
        head.add(Cell.t("Extra", S_HEADER));
        head.add(Cell.t("Jantar (€)", S_HEADER));
        head.add(Cell.t("Nota", S_HEADER));

        for (Row r : p.rows) {
            LocalDate dt = parseDate(r.date);
            RowData row = sh.row(17);
            row.add(Cell.date(dt, S_DATE));
            row.add(Cell.t(dt == null ? "" : weekdayPt(dt), S_CENTER));
            row.add(Cell.t(typeLabel(r.type), S_CENTER));
            row.add(Cell.t(r.in, S_CENTER));
            row.add(Cell.t(r.out, S_CENTER));
            row.add(r.workedMin == 0 ? Cell.empty(S_NUM) : Cell.n(hours(r.workedMin), S_NUM));
            row.add(r.overtimeMin == 0 ? Cell.empty(S_NUM) : Cell.n(hours(r.overtimeMin), S_NUM));
            row.add(r.bonusEur == 0 ? Cell.empty(S_MONEY) : Cell.n(r.bonusEur, S_MONEY));
            row.add(Cell.t(r.note, S_TEXT));
        }

        sh.row(10);

        RowData total = sh.row(20);
        total.add(Cell.t("TOTAL", S_TOTAL));
        total.add(Cell.t("", S_TOTAL));
        total.add(Cell.t("", S_TOTAL));
        total.add(Cell.t("", S_TOTAL));
        total.add(Cell.t("", S_TOTAL));
        total.add(Cell.n(hours(p.workedMin), S_TOTAL_NUM));
        total.add(Cell.n(hours(p.overtimeMin), S_TOTAL_NUM));
        total.add(Cell.n(p.bonusTotal, S_TOTAL_NUM));
        total.add(Cell.t(p.bonusDays + (p.bonusDays == 1 ? " jantar" : " jantares"), S_TOTAL));

        return sh;
    }

    private static double hours(int minutes) {
        return Math.round((minutes / 60.0) * 100.0) / 100.0;
    }

    public static String money(double v) {
        return String.format(Locale.ROOT, "%.2f", v).replace('.', ',') + " €";
    }

    // ---------------------------------------------------------------
    // Escrita do .xlsx
    // ---------------------------------------------------------------
    public static byte[] buildWorkbook(Sheet sheet) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<String, byte[]>();
        parts.put("[Content_Types].xml", bytes(contentTypes()));
        parts.put("_rels/.rels", bytes(rootRels()));
        parts.put("xl/workbook.xml", bytes(workbook(sheet.name)));
        parts.put("xl/_rels/workbook.xml.rels", bytes(workbookRels()));
        parts.put("xl/styles.xml", bytes(styles()));
        parts.put("xl/worksheets/sheet1.xml", bytes(sheetXml(sheet)));
        return zip(parts);
    }

    private static String contentTypes() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + "</Types>";
    }

    private static String rootRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
    }

    private static String workbook(String sheetName) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"" + esc(safeSheetName(sheetName)) + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                + "<calcPr calcId=\"191029\" fullCalcOnLoad=\"1\"/>"
                + "</workbook>";
    }

    private static String safeSheetName(String n) {
        String s = (n == null || n.trim().isEmpty()) ? "Folha1" : n.trim();
        s = s.replaceAll("[\\\\/?*\\[\\]:]", " ");
        if (s.length() > 31) { s = s.substring(0, 31); }
        return s;
    }

    private static String workbookRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>";
    }

    private static String styles() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<numFmts count=\"3\">"
                + "<numFmt numFmtId=\"164\" formatCode=\"dd/mm/yyyy\"/>"
                + "<numFmt numFmtId=\"165\" formatCode=\"0.00\"/>"
                + "<numFmt numFmtId=\"166\" formatCode=\"#,##0.00\"/>"
                + "</numFmts>"
                + "<fonts count=\"5\">"
                + "<font><sz val=\"11\"/><color rgb=\"FF1F2937\"/><name val=\"Calibri\"/></font>"
                + "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font>"
                + "<font><b/><sz val=\"15\"/><color rgb=\"FF1F2937\"/><name val=\"Calibri\"/></font>"
                + "<font><i/><sz val=\"10\"/><color rgb=\"FF6B7280\"/><name val=\"Calibri\"/></font>"
                + "<font><b/><sz val=\"11\"/><color rgb=\"FF1F2937\"/><name val=\"Calibri\"/></font>"
                + "</fonts>"
                + "<fills count=\"5\">"
                + "<fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1F2937\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF3F4F6\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFFFF7E6\"/><bgColor indexed=\"64\"/></patternFill></fill>"
                + "</fills>"
                + "<borders count=\"3\">"
                + "<border><left/><right/><top/><bottom/><diagonal/></border>"
                + "<border><left/><right/><top style=\"thin\"><color rgb=\"FF9CA3AF\"/></top><bottom/><diagonal/></border>"
                + "<border><left/><right/><top style=\"thin\"><color rgb=\"FF1F2937\"/></top><bottom style=\"double\"><color rgb=\"FF1F2937\"/></bottom><diagonal/></border>"
                + "</borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"10\">"
                // 0 texto
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
                // 1 cabeçalho
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\" wrapText=\"1\"/></xf>"
                // 2 data
                + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                // 3 número
                + "<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                // 4 título
                + "<xf numFmtId=\"0\" fontId=\"2\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
                // 5 subtítulo
                + "<xf numFmtId=\"0\" fontId=\"3\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
                // 6 total texto
                + "<xf numFmtId=\"0\" fontId=\"4\" fillId=\"3\" borderId=\"2\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\"/></xf>"
                // 7 total número
                + "<xf numFmtId=\"165\" fontId=\"4\" fillId=\"3\" borderId=\"2\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                // 8 dinheiro
                + "<xf numFmtId=\"166\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                // 9 centrado
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\"><alignment horizontal=\"center\" vertical=\"center\"/></xf>"
                + "</cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>";
    }

    private static String sheetXml(Sheet sh) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        sb.append("<sheetViews><sheetView tabSelected=\"1\" workbookViewId=\"0\">");
        if (sh.freezeRows > 0) {
            sb.append("<pane ySplit=\"").append(sh.freezeRows)
              .append("\" topLeftCell=\"A").append(sh.freezeRows + 1)
              .append("\" activePane=\"bottomLeft\" state=\"frozen\"/>");
        }
        sb.append("</sheetView></sheetViews>");
        sb.append("<sheetFormatPr defaultRowHeight=\"16\"/>");

        if (sh.widths != null && sh.widths.length > 0) {
            sb.append("<cols>");
            for (int i = 0; i < sh.widths.length; i++) {
                sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                  .append("\" width=\"").append(sh.widths[i]).append("\" customWidth=\"1\"/>");
            }
            sb.append("</cols>");
        }

        sb.append("<sheetData>");
        int rowNum = 1;
        for (RowData r : sh.rows) {
            sb.append("<row r=\"").append(rowNum).append('"');
            if (r.height != null) {
                sb.append(" ht=\"").append(r.height).append("\" customHeight=\"1\"");
            }
            if (r.cells.isEmpty()) {
                sb.append("/>");
            } else {
                sb.append('>');
                for (int i = 0; i < r.cells.size(); i++) {
                    Cell c = r.cells.get(i);
                    if (c == null) { continue; }
                    appendCell(sb, col(i) + rowNum, c);
                }
                sb.append("</row>");
            }
            rowNum++;
        }
        sb.append("</sheetData>");
        sb.append("<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.5\" header=\"0.3\" footer=\"0.3\"/>");
        sb.append("</worksheet>");
        return sb.toString();
    }

    private static void appendCell(StringBuilder sb, String ref, Cell c) {
        sb.append("<c r=\"").append(ref).append('"');
        if (c.style != 0) { sb.append(" s=\"").append(c.style).append('"'); }
        if (c.dateSerial != null) {
            sb.append("><v>").append(c.dateSerial).append("</v></c>");
        } else if (c.number != null) {
            sb.append("><v>").append(num(c.number)).append("</v></c>");
        } else {
            String t = c.text == null ? "" : c.text;
            if (t.isEmpty()) {
                sb.append("/>");
            } else {
                sb.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                  .append(esc(t)).append("</t></is></c>");
            }
        }
    }

    public static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            return Long.toString((long) v);
        }
        // 10 casas: uma fração de dia (hora) tem de manter precisão ao segundo
        BigDecimal bd = new BigDecimal(v).setScale(10, RoundingMode.HALF_UP).stripTrailingZeros();
        return bd.toPlainString();
    }

    public static String col(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index + 1;
        while (n > 0) {
            int r = (n - 1) % 26;
            sb.insert(0, (char) ('A' + r));
            n = (n - 1) / 26;
        }
        return sb.toString();
    }

    public static int colIndex(String letters) {
        int n = 0;
        for (int i = 0; i < letters.length(); i++) {
            char c = letters.charAt(i);
            if (c >= 'A' && c <= 'Z') { n = n * 26 + (c - 'A' + 1); }
            else if (c >= 'a' && c <= 'z') { n = n * 26 + (c - 'a' + 1); }
        }
        return n - 1;
    }

    public static String esc(String s) {
        if (s == null) { return ""; }
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&apos;"); break;
                default:
                    if (c < 0x20 && c != '\t' && c != '\n') { break; }
                    b.append(c);
            }
        }
        return b.toString();
    }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    public static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(16384);
        ZipOutputStream zos = new ZipOutputStream(bos);
        try {
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                ZipEntry ze = new ZipEntry(e.getKey());
                ze.setTime(1700000000000L);
                zos.putNextEntry(ze);
                zos.write(e.getValue());
                zos.closeEntry();
            }
        } finally {
            zos.close();
        }
        return bos.toByteArray();
    }

    public static Map<String, byte[]> unzip(byte[] data) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data));
        try {
            ZipEntry ze;
            byte[] buf = new byte[8192];
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.isDirectory()) { continue; }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                int n;
                while ((n = zis.read(buf)) > 0) { bos.write(buf, 0, n); }
                out.put(ze.getName(), bos.toByteArray());
            }
        } finally {
            zis.close();
        }
        return out;
    }

    public static String str(byte[] b) { return new String(b, StandardCharsets.UTF_8); }
}
