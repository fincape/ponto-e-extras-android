package pt.horasextra.xlsx;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Preenchimento do mapa de extras da empresa.
 *
 * O formato é horizontal: a linha de cabeçalho tem os dias 1..31 nas colunas e,
 * por baixo, uma linha por rubrica — "Horas Extras", "Jantares",
 * "Folgas Gozadas" e "Feriados". Os totais e os valores em euros são fórmulas
 * da própria folha e ficam intactos (recalculam ao abrir).
 *
 * Só se escreve onde há dados: células com fórmula nunca são tocadas, e as
 * células que a empresa já preenche (por exemplo feriados) não são apagadas.
 */
public final class MapaExtras {

    private MapaExtras() { }

    private static final String HORAS = "horas";
    private static final String JANTARES = "jantares";
    private static final String FOLGAS = "folgas";
    private static final String FERIADOS = "feriados";

    /** Devolve null quando a folha não é deste formato. */
    public static XlsxFill.Result fill(byte[] template, Excel.Payload p) throws Exception {
        Map<String, byte[]> parts = Excel.unzip(template);
        XlsxFill.SheetRef ref = XlsxFill.pickSheet(parts);
        String xml = Excel.str(parts.get(ref.path));

        int open = xml.indexOf("<sheetData");
        int close = xml.indexOf("</sheetData>");
        if (open < 0 || close < 0) { return null; }
        int dataStart = xml.indexOf('>', open) + 1;
        String head = xml.substring(0, dataStart);
        String body = xml.substring(dataStart, close);
        String tail = xml.substring(close);

        List<String> shared = XlsxFill.readSharedStrings(parts);
        List<XlsxFill.XRow> rows = XlsxFill.parseRows(body, shared);

        // 1) a linha em que as colunas têm 1, 2, 3, ... (os dias do mês)
        XlsxFill.XRow header = null;
        Map<Integer, Integer> dayCol = null;
        for (XlsxFill.XRow r : rows) {
            Map<Integer, Integer> m = dayHeader(r);
            if (m != null) {
                header = r;
                dayCol = m;
                break;
            }
        }
        if (header == null || dayCol == null) { return null; }

        // 2) as rubricas estão nas linhas logo a seguir, até à primeira em branco
        Map<String, XlsxFill.XRow> labels = new LinkedHashMap<String, XlsxFill.XRow>();
        int start = rows.indexOf(header) + 1;
        for (int i = start; i < rows.size(); i++) {
            XlsxFill.XRow r = rows.get(i);
            String label = rowLabel(r);
            if (label == null || label.trim().isEmpty()) { break; }
            String kind = kindOf(label);
            if (kind != null && !labels.containsKey(kind)) { labels.put(kind, r); }
        }
        if (!labels.containsKey(HORAS)) { return null; }

        // 3) escrever dia a dia
        int dias = 0;
        int valores = 0;
        for (Excel.Row day : p.rows) {
            LocalDate d = Excel.parseDate(day.date);
            if (d == null) { continue; }
            Integer col = dayCol.get(d.getDayOfMonth());
            if (col == null) { continue; }

            String type = day.type == null ? "" : day.type;

            if ("work".equals(type)) {
                double horas = meiaHora(day.overtimeMin);
                valores += put(labels.get(HORAS), col, horas);
                if (day.bonusEur > 0) {
                    valores += put(labels.get(JANTARES), col, 1);
                }
                dias++;
            } else if ("off".equals(type)) {
                valores += put(labels.get(FOLGAS), col, 1);
                dias++;
            }
            // Férias, baixa e feriados não têm rubrica escrita por nós:
            // os feriados já vêm preenchidos na folha e ficam intocados.
        }

        if (dias == 0) {
            throw new IllegalStateException(
                    "A folha foi reconhecida mas não havia dias para preencher. "
                            + "Confirma o mês escolhido na app.");
        }

        StringBuilder sb = new StringBuilder(body.length() + 1024);
        for (XlsxFill.XRow r : rows) { sb.append(r.toXml()); }

        String newXml = head + sb + tail;
        String wbXml = XlsxFill.forceCalc(Excel.str(parts.get("xl/workbook.xml")));

        Map<String, byte[]> out = new LinkedHashMap<String, byte[]>(parts);
        out.put(ref.path, newXml.getBytes(StandardCharsets.UTF_8));
        out.put("xl/workbook.xml", wbXml.getBytes(StandardCharsets.UTF_8));

        StringBuilder resumo = new StringBuilder();
        resumo.append("Folha \"").append(ref.name).append("\": ")
                .append(dias).append(" dias, ").append(valores).append(" valores · ")
                .append("Horas Extras");
        if (labels.containsKey(JANTARES)) { resumo.append(", Jantares"); }
        if (labels.containsKey(FOLGAS)) { resumo.append(", Folgas"); }
        resumo.append(" · feriados e totais intocados");

        return new XlsxFill.Result(Excel.zip(out), resumo.toString());
    }

    /**
     * Lê um mapa já preenchido e devolve texto, uma linha por dia:
     *   M<TAB>2026-10            (mês do título, pode vir vazio)
     *   D<TAB>dia<TAB>extraMin<TAB>jantar<TAB>folga
     */
    public static String read(byte[] template) throws Exception {
        Map<String, byte[]> parts = Excel.unzip(template);
        XlsxFill.SheetRef ref = XlsxFill.pickSheet(parts);
        String xml = Excel.str(parts.get(ref.path));

        int open = xml.indexOf("<sheetData");
        int close = xml.indexOf("</sheetData>");
        if (open < 0 || close < 0) {
            throw new IllegalStateException("A folha não tem dados.");
        }
        int dataStart = xml.indexOf('>', open) + 1;
        String body = xml.substring(dataStart, close);

        List<String> shared = XlsxFill.readSharedStrings(parts);
        List<XlsxFill.XRow> rows = XlsxFill.parseRows(body, shared);

        String mes = findMonth(rows);

        XlsxFill.XRow header = null;
        Map<Integer, Integer> dayCol = null;
        for (XlsxFill.XRow r : rows) {
            Map<Integer, Integer> m = dayHeader(r);
            if (m != null) {
                header = r;
                dayCol = m;
                break;
            }
        }
        if (header == null || dayCol == null) {
            throw new IllegalStateException("Não reconheci os dias (1..31) nesta folha.");
        }

        Map<String, XlsxFill.XRow> labels = new LinkedHashMap<String, XlsxFill.XRow>();
        int start = rows.indexOf(header) + 1;
        for (int i = start; i < rows.size(); i++) {
            XlsxFill.XRow r = rows.get(i);
            String label = rowLabel(r);
            if (label == null || label.trim().isEmpty()) { break; }
            String kind = kindOf(label);
            if (kind != null && !labels.containsKey(kind)) { labels.put(kind, r); }
        }
        if (!labels.containsKey(HORAS)) {
            throw new IllegalStateException("Não encontrei a linha \"Horas Extras\" nesta folha.");
        }

        StringBuilder sb = new StringBuilder(512);
        sb.append("M\t").append(mes == null ? "" : mes).append('\n');

        // coluna do TOTAL: é lá que está o potencial de folgas/feriados do mês
        int colTotal = -1;
        for (XlsxFill.XCell c : header.cells) {
            String t = XlsxFill.norm(c.innerText);
            if (t.contains("total")) {
                colTotal = c.col;
                break;
            }
        }

        int marcadas = 0;
        int n = 0;
        for (Map.Entry<Integer, Integer> e : dayCol.entrySet()) {
            int dia = e.getKey();
            int col = e.getValue();
            String extraTxt = cellText(labels.get(HORAS), col);
            boolean jantar = isOn(cellText(labels.get(JANTARES), col));
            boolean folga = isOn(cellText(labels.get(FOLGAS), col));
            if (folga) { marcadas++; }
            if (extraTxt.isEmpty() && !jantar && !folga) { continue; }

            int extraMin = 0;
            if (!extraTxt.isEmpty()) {
                try {
                    extraMin = (int) Math.round(Double.parseDouble(extraTxt.replace(',', '.')) * 60);
                } catch (NumberFormatException ex) {
                    extraMin = 0;
                }
            }
            if (extraMin < 0) { extraMin = 0; }

            sb.append("D\t").append(dia).append('\t').append(extraMin).append('\t')
              .append(jantar ? 1 : 0).append('\t').append(folga ? 1 : 0).append('\n');
            n++;
        }
        if (n == 0) {
            throw new IllegalStateException("Não há dias preenchidos nessa folha.");
        }

        // Potencial do mês: base de folgas + feriados.
        //
        // O TOTAL da linha das folgas é uma fórmula e o valor em cache pode
        // vir desatualizado (é o que acontece nas folhas exportadas do Google
        // Sheets e por vezes do Excel). Somar-lhe as folgas marcadas contava-as
        // duas vezes quando o cache era de antes de as folgas serem marcadas.
        // A base (ex.: AL8 = 8 folgas) e os feriados estão nas constantes da
        // linha "Feriados", por isso o potencial sai daí.
        int potencial = 0;
        XlsxFill.XRow feriadosRow = labels.get(FERIADOS);
        double baseFolgas = -1;
        int feriadosMes = -1;
        if (colTotal >= 0 && feriadosRow != null) {
            feriadosMes = Math.max(0,
                    (int) Math.round(numOr(cellText(feriadosRow, colTotal), 0)));
            int contados = 0;
            for (Map.Entry<Integer, Integer> e : dayCol.entrySet()) {
                String t = cellText(feriadosRow, e.getValue()).trim();
                if (!t.isEmpty() && !"0".equals(t) && !"0.0".equals(t)) { contados++; }
            }
            feriadosMes = Math.max(feriadosMes, contados);
            for (XlsxFill.XCell c : feriadosRow.cells) {
                if (c.col <= colTotal || c.hasFormula) { continue; }
                double v = numOr(c.innerText, -1);
                if (v > 0) { baseFolgas = v; break; }
            }
        }
        if (baseFolgas > 0 && (int) Math.round(baseFolgas) >= marcadas) {
            potencial = (int) Math.round(baseFolgas) + Math.max(0, feriadosMes);
        } else if (colTotal >= 0 && labels.containsKey(FOLGAS)) {
            // Último recurso: o método antigo (TOTAL + folgas marcadas).
            double v = numOr(cellText(labels.get(FOLGAS), colTotal), 0);
            potencial = (int) Math.round(v) + marcadas;
        }
        if (potencial > 0) {
            sb.append("P\t").append(potencial).append('\n');
        }

        return sb.toString();
    }

    private static final String[] MESES = {
            "janeiro", "fevereiro", "marco", "abril", "maio", "junho",
            "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"
    };

    /** Procura o mês no título da folha (ex.: "Novembro_2026"). */
    private static String findMonth(List<XlsxFill.XRow> rows) {
        int lim = Math.min(rows.size(), 8);
        for (int i = 0; i < lim; i++) {
            for (XlsxFill.XCell c : rows.get(i).cells) {
                String t = XlsxFill.norm(c.innerText);
                if (t.isEmpty()) { continue; }
                for (int m = 0; m < MESES.length; m++) {
                    if (!t.contains(MESES[m])) { continue; }
                    Matcher mm = Pattern.compile("(20\\d{2})").matcher(t);
                    if (mm.find()) {
                        int mes = m + 1;
                        return mm.group(1) + "-" + (mes < 10 ? "0" : "") + mes;
                    }
                }
            }
        }
        return null;
    }

    private static String cellText(XlsxFill.XRow row, int col) {
        if (row == null) { return ""; }
        XlsxFill.XCell c = row.cell(col);
        if (c == null || c.innerText == null) { return ""; }
        return c.innerText.trim();
    }

    private static double numOr(String t, double fallback) {
        if (t == null || t.trim().isEmpty()) { return fallback; }
        try {
            return Double.parseDouble(t.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean isOn(String t) {
        return t != null && !t.isEmpty() && !"0".equals(t) && !"0.0".equals(t);
    }

    /**
     * A empresa conta as horas em meias horas: 1h14 -> 1h00, 1h25 -> 1h30.
     * Arredonda ao múltiplo de 30 minutos mais próximo (o .5 sobe).
     */
    private static double meiaHora(int minutos) {
        int arredondado = (int) Math.round(minutos / 30.0) * 30;
        return arredondado / 60.0;
    }

    /** Mapa dia -> coluna, a partir de uma linha com 1, 2, 3, ... */
    private static Map<Integer, Integer> dayHeader(XlsxFill.XRow row) {
        Map<Integer, Integer> m = new LinkedHashMap<Integer, Integer>();
        int expect = 1;
        for (XlsxFill.XCell c : row.cells) {
            String t = c.innerText == null ? "" : c.innerText.trim().replace(',', '.');
            if (t.isEmpty()) { continue; }
            double dv;
            try {
                dv = Double.parseDouble(t);
            } catch (NumberFormatException e) {
                continue;
            }
            // os dias podem vir como 1 ou como 1.0 (folhas exportadas do Drive)
            int v = (int) Math.round(dv);
            if (Math.abs(dv - v) > 0.0001 || v < 0) { continue; }
            if (v == expect) {
                m.put(v, c.col);
                expect++;
            } else if (v == 1) {
                m.clear();
                m.put(1, c.col);
                expect = 2;
            }
        }
        return m.size() >= 10 ? m : null;
    }

    /** Primeiro texto não vazio nas primeiras colunas (A..D). */
    private static String rowLabel(XlsxFill.XRow row) {
        for (XlsxFill.XCell c : row.cells) {
            if (c.col > 3) { break; }
            String t = c.innerText == null ? "" : c.innerText.trim();
            if (!t.isEmpty()) { return t; }
        }
        return "";
    }

    private static String kindOf(String label) {
        String n = XlsxFill.norm(label);
        if (n.contains("jantar")) { return JANTARES; }
        if (n.contains("extra")) { return HORAS; }
        if (n.contains("folga") && n.contains("feriado")) { return null; }
        if (n.contains("folga")) { return FOLGAS; }
        if (n.contains("feriado")) { return FERIADOS; }
        return null;
    }

    /** Escreve um valor; devolve 1 se escreveu, 0 se não havia onde. */
    private static int put(XlsxFill.XRow row, int col, double value) {
        if (row == null) { return 0; }
        XlsxFill.XCell cell = row.cell(col);
        if (cell != null && cell.hasFormula) { return 0; }
        if (cell == null) {
            cell = new XlsxFill.XCell();
            cell.col = col;
            cell.row = row.r;
            cell.ref = Excel.col(col) + row.r;
            cell.attrs = " r=\"" + cell.ref + "\"";
            row.cells.add(cell);
            row.sort();
        }
        cell.setValue(value);
        return 1;
    }
}
