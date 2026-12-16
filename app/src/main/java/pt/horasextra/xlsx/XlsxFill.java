package pt.horasextra.xlsx;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Preenche a folha de Excel que a empresa fornece.
 *
 * Princípios:
 *  - Não se inventa formato: escreve-se nas células do ficheiro original.
 *  - Nunca se escreve por cima de uma fórmula (o ficheiro da empresa costuma
 *    calcular totais sozinho); as fórmulas ficam intactas e recalculam ao abrir.
 *  - Estilos, larguras, merges e as restantes folhas ficam como estavam.
 */
public final class XlsxFill {

    private XlsxFill() { }

    // ---------------------------------------------------------------
    // Deteção de colunas
    // ---------------------------------------------------------------
    static final int F_NONE = 0;
    static final int F_DATE = 1;
    static final int F_IN = 2;
    static final int F_OUT = 3;
    static final int F_BREAK = 4;
    static final int F_WORKED = 5;
    static final int F_OVERTIME = 6;
    static final int F_BONUS = 7;
    static final int F_NOTE = 8;
    static final int F_TYPE = 9;

    private static final String[] FIELD_NAMES = {
            "", "data", "entrada", "saída", "pausa", "horas", "extra", "prémio", "nota", "tipo"
    };

    static String norm(String s) {
        if (s == null) { return ""; }
        String d = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return d.toLowerCase(Locale.ROOT).replace('\n', ' ').trim();
    }

    static int fieldOf(String header) {
        String h = norm(header);
        if (h.isEmpty()) { return F_NONE; }

        // ordem: do mais específico para o mais genérico
        if (h.contains("premio") || h.contains("subsidio") || h.contains("compensa")
                || h.contains("jantar") || h.contains("premio")) {
            return F_BONUS;
        }
        if (h.contains("extra") || h.contains("suplement") || h.contains("adicional")) {
            return F_OVERTIME;
        }
        if (h.contains("pausa") || h.contains("intervalo") || h.contains("almoco")
                || h.contains("refeicao")) {
            return F_BREAK;
        }
        if (h.contains("entrada") || h.contains("inicio") || h.contains("inicio turno")) {
            return F_IN;
        }
        if (h.contains("saida") || h.contains("fim") || h.contains("termino")) {
            return F_OUT;
        }
        if (h.startsWith("data") || h.equals("dia") || h.contains(" data")) {
            return F_DATE;
        }
        if (h.contains("hora") || h.contains("trabalh")) {
            return F_WORKED;
        }
        if (h.contains("nota") || h.contains("obs") || h.contains("coment")) {
            return F_NOTE;
        }
        if (h.contains("tipo") || h.contains("codigo")) {
            return F_TYPE;
        }
        return F_NONE;
    }

    // ---------------------------------------------------------------
    // Resultado
    // ---------------------------------------------------------------
    public static final class Result {
        public final byte[] bytes;
        public final String summary;

        Result(byte[] bytes, String summary) {
            this.bytes = bytes;
            this.summary = summary;
        }
    }

    // ---------------------------------------------------------------
    // Entrada principal
    // ---------------------------------------------------------------
    public static Result fill(byte[] template, Excel.Payload p) throws Exception {
        Map<String, byte[]> parts = Excel.unzip(template);

        SheetRef ref = pickSheet(parts);
        String xml = Excel.str(parts.get(ref.path));

        List<String> shared = readSharedStrings(parts);

        // separar cabeça / sheetData / cauda
        int open = xml.indexOf("<sheetData");
        int close = xml.indexOf("</sheetData>");
        if (open < 0 || close < 0) {
            throw new IllegalStateException("A folha não tem dados (sheetData).");
        }
        int dataStart = xml.indexOf('>', open) + 1;
        String head = xml.substring(0, dataStart);
        String body = xml.substring(dataStart, close);
        String tail = xml.substring(close);

        List<XRow> rows = parseRows(body, shared);

        // detetar cabeçalho e colunas
        int headerIdx = -1;
        int bestScore = 0;
        Map<Integer, Integer> bestMap = null;
        int limit = Math.min(rows.size(), 25);
        for (int i = 0; i < limit; i++) {
            Map<Integer, Integer> map = mapRow(rows.get(i));
            int score = (map.containsValue(F_DATE) ? 4 : 0)
                    + (map.containsValue(F_IN) ? 2 : 0)
                    + (map.containsValue(F_OUT) ? 2 : 0)
                    + (map.containsValue(F_WORKED) ? 2 : 0)
                    + (map.containsValue(F_OVERTIME) ? 2 : 0)
                    + (map.containsValue(F_BONUS) ? 1 : 0);
            if (score > bestScore) {
                bestScore = score;
                headerIdx = i;
                bestMap = map;
            }
        }

        if (headerIdx < 0 || bestMap == null || bestScore < 4) {
            throw new IllegalStateException(
                    "Não reconheci as colunas da folha. Cabeçalhos encontrados: " + firstHeaders(rows));
        }

        Map<Integer, Integer> colMap = bestMap;
        final int headerRowNum = rows.get(headerIdx).r;
        int dateCol = -1;
        for (Map.Entry<Integer, Integer> e : colMap.entrySet()) {
            if (e.getValue() == F_DATE) { dateCol = e.getKey(); }
        }
        if (dateCol < 0) {
            throw new IllegalStateException("A folha não tem coluna de data.");
        }

        // mapear linhas -> dias
        Map<Integer, Integer> dayToRow = new LinkedHashMap<Integer, Integer>();
        List<XRow> dataRows = new ArrayList<XRow>(rows.subList(headerIdx + 1, rows.size()));
        Map<Integer, Integer> keyedByDay = new HashMap<Integer, Integer>();
        int parsedDates = 0;
        for (XRow r : dataRows) {
            XCell c = r.cell(dateCol);
            if (c == null) { continue; }
            LocalDate d = asDate(c, p.month);
            if (d != null && d.getMonthValue() == monthOf(p.month)) {
                keyedByDay.put(d.getDayOfMonth(), r.r);
                parsedDates++;
            }
        }

        boolean keyed = parsedDates >= 5;
        int firstDataRow = dataRows.isEmpty() ? (rows.isEmpty() ? 2 : rows.get(rows.size() - 1).r + 1)
                : dataRows.get(0).r;

        int daysInMonth = LocalDate.of(yearOf(p.month), monthOf(p.month), 1).lengthOfMonth();
        for (int day = 1; day <= daysInMonth; day++) {
            if (keyed) {
                Integer rowNum = keyedByDay.get(day);
                if (rowNum == null) { continue; }
                dayToRow.put(day, rowNum);
            } else {
                dayToRow.put(day, firstDataRow + day - 1);
            }
        }

        // onde está cada linha no body
        Map<Integer, XRow> byRowNum = new HashMap<Integer, XRow>();
        for (XRow r : rows) { byRowNum.put(r.r, r); }

        int written = 0;
        int skippedFormulas = 0;
        List<String> usedFields = new ArrayList<String>();

        for (Excel.Row day : p.rows) {
            LocalDate d = Excel.parseDate(day.date);
            if (d == null) { continue; }
            Integer rowNum = dayToRow.get(d.getDayOfMonth());
            if (rowNum == null) { continue; }

            XRow row = byRowNum.get(rowNum);
            boolean isNew = false;
            if (row == null) {
                row = new XRow();
                row.r = rowNum;
                row.attrs = " r=\"" + rowNum + "\"";
                byRowNum.put(rowNum, row);
                rows.add(row);
                isNew = true;
            }

            boolean touched = false;
            for (Map.Entry<Integer, Integer> e : colMap.entrySet()) {
                int col = e.getKey();
                int field = e.getValue();
                if (field == F_NONE || field == F_TYPE) { continue; }

                XCell cell = row.cell(col);
                if (cell != null && cell.hasFormula) { skippedFormulas++; continue; }

                Object value = valueFor(field, day, d, cell);
                if (value == null) { continue; }

                if (cell == null) {
                    cell = new XCell();
                    cell.col = col;
                    cell.row = rowNum;
                    cell.ref = Excel.col(col) + rowNum;
                    cell.attrs = " r=\"" + cell.ref + "\"";
                    row.cells.add(cell);
                    row.sort();
                }
                cell.setValue(value);
                touched = true;
                if (!usedFields.contains(FIELD_NAMES[field])) { usedFields.add(FIELD_NAMES[field]); }
            }
            if (touched) { written++; }
            if (isNew && row.cells.isEmpty()) { rows.remove(row); }
        }

        // reemitir sheetData (por ordem de linha, mesmo que se tenham criado linhas)
        rows.sort((a, b) -> Integer.compare(a.r, b.r));
        StringBuilder sb = new StringBuilder(body.length() + 4096);
        for (XRow r : rows) { sb.append(r.toXml()); }

        String newXml = head + sb + tail;

        // forçar recálculo ao abrir
        String wbXml = Excel.str(parts.get("xl/workbook.xml"));
        wbXml = forceCalc(wbXml);

        Map<String, byte[]> out = new LinkedHashMap<String, byte[]>(parts);
        out.put(ref.path, newXml.getBytes("UTF-8"));
        out.put("xl/workbook.xml", wbXml.getBytes("UTF-8"));

        StringBuilder cols = new StringBuilder();
        for (Map.Entry<Integer, Integer> e : colMap.entrySet()) {
            if (e.getValue() == F_NONE) { continue; }
            if (cols.length() > 0) { cols.append(", "); }
            cols.append(FIELD_NAMES[e.getValue()]).append('=').append(Excel.col(e.getKey()));
        }

        String summary = "Folha \"" + ref.name + "\": " + written + " dias preenchidos"
                + " (cabeçalho na linha " + headerRowNum + ")"
                + " · " + cols;
        if (skippedFormulas > 0) {
            summary += " · " + skippedFormulas + " fórmulas preservadas";
        }
        if (!keyed) {
            summary += " · sem datas na folha, preenchido por ordem dos dias";
        }
        return new Result(Excel.zip(out), summary);
    }

    private static String join(List<String> list, String sep) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) { b.append(sep); }
            b.append(list.get(i));
        }
        return b.toString();
    }

    private static Object valueFor(int field, Excel.Row day, LocalDate d, XCell existing) {
        boolean numeric = existing == null || existing.isNumeric();
        switch (field) {
            case F_DATE:
                return numeric
                        ? (Object) (double) (d.toEpochDay() + 25569L)
                        : (Object) String.format(Locale.ROOT, "%02d/%02d/%d",
                        d.getDayOfMonth(), d.getMonthValue(), d.getYear());
            case F_IN:
            case F_OUT: {
                String t = field == F_IN ? day.in : day.out;
                if (t == null || t.trim().isEmpty()) {
                    return "";
                }
                int min = parseTime(t);
                if (min < 0) { return null; }
                return numeric ? (Object) (min / 1440.0) : (Object) t;
            }
            case F_BREAK:
                return day.breakMin == 0 ? (Object) "" : (Object) (double) day.breakMin;
            case F_WORKED:
                return day.workedMin == 0 ? (Object) "" : (Object) round2(day.workedMin / 60.0);
            case F_OVERTIME:
                return day.overtimeMin == 0 ? (Object) "" : (Object) round2(day.overtimeMin / 60.0);
            case F_BONUS:
                return day.bonusEur == 0 ? (Object) "" : (Object) day.bonusEur;
            case F_NOTE:
                return day.note == null ? "" : day.note;
            default:
                return null;
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    static int parseTime(String t) {
        Matcher m = Pattern.compile("(\\d{1,2})\\s*[:hH.,]\\s*(\\d{2})").matcher(t);
        if (m.find()) {
            return Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
        }
        Matcher m2 = Pattern.compile("^(\\d{1,2})$").matcher(t.trim());
        if (m2.find()) { return Integer.parseInt(m2.group(1)) * 60; }
        return -1;
    }

    static int monthOf(String monthKey) {
        try { return Integer.parseInt(monthKey.substring(5, 7)); } catch (Exception e) { return 1; }
    }

    static int yearOf(String monthKey) {
        try { return Integer.parseInt(monthKey.substring(0, 4)); } catch (Exception e) { return 2026; }
    }

    static LocalDate asDate(XCell c, String monthKey) {
        if (c == null) { return null; }
        String v = c.textValue();
        if (v == null) { return null; }
        v = v.trim();
        if (v.isEmpty()) { return null; }

        Matcher m = Pattern.compile("^(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{2,4})$").matcher(v);
        if (m.find()) {
            int day = Integer.parseInt(m.group(1));
            int mon = Integer.parseInt(m.group(2));
            int year = Integer.parseInt(m.group(3));
            if (year < 100) { year += 2000; }
            try { return LocalDate.of(year, mon, day); } catch (Exception e) { return null; }
        }
        m = Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})$").matcher(v);
        if (m.find()) {
            try {
                return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3)));
            } catch (Exception e) { return null; }
        }
        // número de série do Excel
        try {
            double serial = Double.parseDouble(v);
            if (serial > 10000 && serial < 80000) {
                return LocalDate.ofEpochDay((long) serial - 25569L);
            }
            if (serial >= 1 && serial <= 31) {
                try {
                    return LocalDate.of(yearOf(monthKey), monthOf(monthKey), (int) serial);
                } catch (Exception e) { return null; }
            }
        } catch (NumberFormatException ignored) {
            // não é número
        }
        return null;
    }

    // ---------------------------------------------------------------
    // Escolha da folha
    // ---------------------------------------------------------------
    static final class SheetRef {
        String name;
        String path;
    }

    static SheetRef pickSheet(Map<String, byte[]> parts) throws Exception {
        String wb = Excel.str(parts.get("xl/workbook.xml"));
        String rels = parts.containsKey("xl/_rels/workbook.xml.rels")
                ? Excel.str(parts.get("xl/_rels/workbook.xml.rels")) : "";

        Map<String, String> relTarget = new HashMap<String, String>();
        Matcher rm = Pattern.compile("<Relationship\\b([^>]*?)/?>").matcher(rels);
        while (rm.find()) {
            String attrs = rm.group(1);
            String id = attr(attrs, "Id");
            String target = attr(attrs, "Target");
            if (id != null && target != null) { relTarget.put(id, target); }
        }

        List<SheetRef> list = new ArrayList<SheetRef>();
        Matcher sm = Pattern.compile("<sheet\\b([^>]*?)/?>").matcher(wb);
        while (sm.find()) {
            String attrs = sm.group(1);
            String name = attr(attrs, "name");
            String rid = attr(attrs, "r:id");
            if (name == null || rid == null) { continue; }
            String target = relTarget.get(rid);
            if (target == null) { continue; }
            SheetRef ref = new SheetRef();
            ref.name = name;
            ref.path = target.startsWith("/") ? target.substring(1) : ("xl/" + target);
            if (parts.containsKey(ref.path)) { list.add(ref); }
        }
        if (list.isEmpty()) { throw new IllegalStateException("O ficheiro não tem folhas de cálculo."); }

        String[] prefs = { "hora", "mapa", "mes", "folha", "registo", "ponto" };
        for (String pref : prefs) {
            for (SheetRef r : list) {
                if (norm(r.name).contains(pref)) { return r; }
            }
        }
        return list.get(0);
    }

    static String attr(String attrs, String name) {
        Matcher m = Pattern.compile("(?:^|\\s)" + Pattern.quote(name) + "\\s*=\\s*\"([^\"]*)\"").matcher(attrs);
        return m.find() ? m.group(1) : null;
    }

    // ---------------------------------------------------------------
    // Nós XML simplificados
    // ---------------------------------------------------------------
    static final class XCell {
        String ref;
        int col;
        int row;
        String attrs = "";
        String inner = "";
        boolean selfClose = true;
        boolean hasFormula;
        String type;
        String style;
        boolean dirty;
        Object value;

        void setValue(Object v) {
            value = v;
            dirty = true;
            // o tipo antigo (ex.: t="s") tem de sair, senão ficariam dois t="..."
            attrs = attrs.replaceAll("\\s+t=\"[^\"]*\"", "");
        }

        boolean isNumeric() {
            if (type == null) { return true; }
            return !("s".equals(type) || "inlineStr".equals(type) || "str".equals(type)
                    || "b".equals(type) || "e".equals(type));
        }

        String textValue() {
            return innerText;
        }

        String innerText;

        String toXml() {
            if (!dirty) {
                if (selfClose) { return "<c" + attrs + "/>"; }
                return "<c" + attrs + ">" + inner + "</c>";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("<c").append(attrs);
            if (value == null || (value instanceof String && ((String) value).isEmpty())) {
                sb.append("/>");
                return sb.toString();
            }
            if (value instanceof Number) {
                sb.append("><v>").append(Excel.num(((Number) value).doubleValue())).append("</v></c>");
            } else {
                sb.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                  .append(Excel.esc((String) value)).append("</t></is></c>");
            }
            return sb.toString();
        }
    }

    static final class XRow {
        int r;
        String attrs = "";
        final List<XCell> cells = new ArrayList<XCell>();
        String rawExtra = "";

        XCell cell(int col) {
            for (XCell c : cells) {
                if (c.col == col) { return c; }
            }
            return null;
        }

        void sort() {
            cells.sort((a, b) -> Integer.compare(a.col, b.col));
        }

        String toXml() {
            StringBuilder sb = new StringBuilder();
            sb.append("<row").append(attrs);
            if (cells.isEmpty()) {
                sb.append("/>");
                return sb.toString();
            }
            sb.append('>');
            for (XCell c : cells) { sb.append(c.toXml()); }
            sb.append("</row>");
            return sb.toString();
        }
    }

    static List<XRow> parseRows(String body, List<String> shared) {
        List<XRow> rows = new ArrayList<XRow>();
        Matcher rm = Pattern.compile("<row\\b([^>]*?)(?:/>|>(.*?)</row>)", Pattern.DOTALL).matcher(body);
        while (rm.find()) {
            XRow row = new XRow();
            row.attrs = rm.group(1) == null ? "" : rm.group(1);
            String rAttr = attr(row.attrs, "r");
            row.r = rAttr == null ? rows.size() + 1 : Integer.parseInt(rAttr.trim());
            String inner = rm.group(2);
            if (inner != null) {
                Matcher cm = Pattern.compile("<c\\b([^>]*?)(?:/>|>(.*?)</c>)", Pattern.DOTALL).matcher(inner);
                while (cm.find()) {
                    XCell c = new XCell();
                    c.attrs = cm.group(1) == null ? "" : cm.group(1);
                    String ref = attr(c.attrs, "r");
                    c.ref = ref;
                    c.col = ref == null ? row.cells.size() : Excel.colIndex(ref.replaceAll("\\d+$", ""));
                    c.row = row.r;
                    c.style = attr(c.attrs, "s");
                    c.type = attr(c.attrs, "t");
                    c.inner = cm.group(2);
                    c.selfClose = cm.group(2) == null;
                    c.hasFormula = c.inner != null && c.inner.contains("<f");
                    c.innerText = cellText(c, shared);
                    row.cells.add(c);
                }
                row.sort();
            }
            rows.add(row);
        }
        return rows;
    }

    static String cellText(XCell c, List<String> shared) {
        if (c.inner == null) { return ""; }
        Matcher m = Pattern.compile("<v[^>]*>(.*?)</v>", Pattern.DOTALL).matcher(c.inner);
        String v = null;
        if (m.find()) { v = m.group(1); }
        if ("s".equals(c.type) && v != null) {
            try {
                int idx = Integer.parseInt(v.trim());
                return idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
            } catch (NumberFormatException e) {
                return "";
            }
        }
        if ("inlineStr".equals(c.type)) {
            Matcher t = Pattern.compile("<t[^>]*>(.*?)</t>", Pattern.DOTALL).matcher(c.inner);
            if (t.find()) { return unescape(t.group(1)); }
            return "";
        }
        return v == null ? "" : unescape(v);
    }

    static String unescape(String s) {
        if (s == null || s.indexOf('&') < 0) { return s; }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '&') {
                out.append(c);
                continue;
            }
            int semi = s.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 10) {
                out.append(c);
                continue;
            }
            String ent = s.substring(i + 1, semi);
            try {
                if ("lt".equals(ent)) { out.append('<'); }
                else if ("gt".equals(ent)) { out.append('>'); }
                else if ("quot".equals(ent)) { out.append('"'); }
                else if ("apos".equals(ent)) { out.append('\''); }
                else if ("amp".equals(ent)) { out.append('&'); }
                else if (ent.charAt(0) == '#') {
                    String num = ent.substring(1);
                    int code = (num.charAt(0) == 'x' || num.charAt(0) == 'X')
                            ? Integer.parseInt(num.substring(1), 16)
                            : Integer.parseInt(num);
                    out.appendCodePoint(code);
                } else {
                    out.append(c);
                    continue;
                }
                i = semi;
            } catch (RuntimeException e) {
                out.append(c);
            }
        }
        return out.toString();
    }

    static List<String> readSharedStrings(Map<String, byte[]> parts) {
        List<String> out = new ArrayList<String>();
        byte[] raw = parts.get("xl/sharedStrings.xml");
        if (raw == null) { return out; }
        String s = Excel.str(raw);
        Matcher m = Pattern.compile("<si>(.*?)</si>", Pattern.DOTALL).matcher(s);
        while (m.find()) {
            String inner = m.group(1);
            StringBuilder txt = new StringBuilder();
            Matcher t = Pattern.compile("<t[^>]*>(.*?)</t>", Pattern.DOTALL).matcher(inner);
            while (t.find()) { txt.append(unescape(t.group(1))); }
            // <r> runs
            if (txt.length() == 0) {
                Matcher rt = Pattern.compile("<r>.*?<t[^>]*>(.*?)</t>.*?</r>", Pattern.DOTALL).matcher(inner);
                while (rt.find()) { txt.append(unescape(rt.group(1))); }
            }
            out.add(txt.toString());
        }
        return out;
    }

    static Map<Integer, Integer> mapRow(XRow row) {
        Map<Integer, Integer> map = new LinkedHashMap<Integer, Integer>();
        for (XCell c : row.cells) {
            int f = fieldOf(c.innerText);
            if (f != F_NONE && !map.containsValue(f)) { map.put(c.col, f); }
        }
        return map;
    }

    static String firstHeaders(List<XRow> rows) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (XRow r : rows) {
            for (XCell c : r.cells) {
                String t = c.innerText == null ? "" : c.innerText.trim();
                if (t.isEmpty()) { continue; }
                if (sb.length() > 0) { sb.append(" | "); }
                sb.append(t);
                n++;
                if (n >= 12) { return sb.toString(); }
            }
            if (n >= 12) { break; }
        }
        return sb.toString();
    }

    static String forceCalc(String wbXml) {
        if (wbXml.contains("<calcPr")) {
            if (wbXml.contains("fullCalcOnLoad")) { return wbXml; }
            return wbXml.replace("<calcPr", "<calcPr fullCalcOnLoad=\"1\"");
        }
        return wbXml.replace("</workbook>", "<calcPr calcId=\"191029\" fullCalcOnLoad=\"1\"/></workbook>");
    }
}
