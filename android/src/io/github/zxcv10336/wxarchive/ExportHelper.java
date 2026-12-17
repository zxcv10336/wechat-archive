package io.github.zxcv10336.wxarchive;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class ExportHelper {

    public static final int F_HTML = 0;
    public static final int F_JSON = 1;
    public static final int F_CSV = 2;
    public static final int F_XLSX = 3;
    public static final int F_PDF = 4;

    public static final String[] LABELS = {
            "HTML 单页（最像原界面）",
            "JSON 原始数据（可再导入）",
            "CSV 表格",
            "Excel 工作簿（.xlsx）",
            "PDF（打印 / 存档）"
    };

    public static String mime(int f) {
        switch (f) {
            case F_HTML: return "text/html";
            case F_JSON: return "application/json";
            case F_CSV: return "text/csv";
            case F_XLSX: return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case F_PDF: return "application/pdf";
            default: return "application/octet-stream";
        }
    }

    public static String ext(int f) {
        switch (f) {
            case F_HTML: return "html";
            case F_JSON: return "json";
            case F_CSV: return "csv";
            case F_XLSX: return "xlsx";
            case F_PDF: return "pdf";
            default: return "dat";
        }
    }

    public static File build(Context ctx, String chat, int fmt) throws Exception {
        ArchiveDb db = ArchiveDb.get(ctx);
        List<Model.Msg> list = (chat == null) ? db.allMessages() : db.messages(chat);

        File dir = new File(ctx.getCacheDir(), "export");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建导出目录");

        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(new Date());
        String base = Model.safeName(chat == null ? "全部记录" : chat) + "-" + stamp;
        File out = new File(dir, base + "." + ext(fmt));

        switch (fmt) {
            case F_HTML: html(chat, list, out); break;
            case F_JSON: json(chat, list, out); break;
            case F_CSV: csv(list, out); break;
            case F_XLSX: xlsx(list, out); break;
            case F_PDF: pdf(chat, list, out); break;
            default: throw new Exception("不支持的格式");
        }
        return out;
    }

    // ---------------- HTML ----------------

    private static void html(String chat, List<Model.Msg> list, File out) throws Exception {
        StringBuilder s = new StringBuilder(1 << 16);
        s.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(esc(chat == null ? "微信归档" : chat)).append("</title><style>")
                .append("*{box-sizing:border-box}body{margin:0;background:#f5f6f8;color:#1b1f27;")
                .append("font:15px/1.7 -apple-system,'PingFang SC','Microsoft YaHei',sans-serif}")
                .append(".head{position:sticky;top:0;background:#fff;border-bottom:1px solid #e3e6eb;padding:14px 18px;z-index:9}")
                .append(".head h1{margin:0;font-size:17px}.head p{margin:3px 0 0;color:#8a93a6;font-size:12px}")
                .append(".wrap{max-width:820px;margin:0 auto;padding:14px 16px 60px}")
                .append(".day{margin:22px 0 10px;color:#8a93a6;font-size:12px;text-align:center}")
                .append(".m{margin-bottom:12px}.who{font-size:12px;color:#8a93a6;margin-bottom:4px}")
                .append(".b{display:inline-block;max-width:100%;background:#fff;border:1px solid #e3e6eb;border-radius:10px;")
                .append("padding:9px 13px;white-space:pre-wrap;word-break:break-word}")
                .append(".t{display:block;margin-top:4px;font-size:11px;color:#b3bac8}")
                .append(".tag{color:#4c8dff}</style></head><body>");
        s.append("<div class=\"head\"><h1>").append(esc(chat == null ? "全部记录" : chat)).append("</h1><p>")
                .append(list.size()).append(" 条 · 导出于 ")
                .append(Model.fullTime(System.currentTimeMillis())).append("</p></div><div class=\"wrap\">");

        String lastDay = null;
        for (Model.Msg m : list) {
            String d = Model.day(m.ts);
            if (!d.equals(lastDay)) {
                s.append("<div class=\"day\">").append(d).append("</div>");
                lastDay = d;
            }
            s.append("<div class=\"m\">");
            String who = (m.sender == null || m.sender.equals(m.chat)) ? m.chat : m.sender;
            s.append("<div class=\"who\">").append(esc(who)).append("</div>");
            s.append("<div class=\"b\">");
            if (m.type == ArchiveDb.TYPE_TEXT) {
                s.append(esc(m.content));
            } else {
                s.append("<span class=\"tag\">").append(esc(m.content)).append("</span>");
            }
            s.append("</div><span class=\"t\">").append(Model.hm(m.ts)).append("</span></div>");
        }
        s.append("</div></body></html>");
        write(out, s.toString().getBytes("UTF-8"));
    }

    // ---------------- JSON ----------------

    private static void json(String chat, List<Model.Msg> list, File out) throws Exception {
        StringBuilder s = new StringBuilder(1 << 16);
        s.append("{\"app\":\"wxarchive\",\"schema\":1,\"chat\":").append(chat == null ? "null" : q(chat))
                .append(",\"exportedAt\":\"").append(Model.fullTime(System.currentTimeMillis()))
                .append("\",\"count\":").append(list.size()).append(",\"messages\":[");
        for (int i = 0; i < list.size(); i++) {
            Model.Msg m = list.get(i);
            if (i > 0) s.append(',');
            s.append("{\"chat\":").append(q(m.chat))
                    .append(",\"sender\":").append(m.sender == null ? "null" : q(m.sender))
                    .append(",\"content\":").append(q(m.content))
                    .append(",\"type\":").append(m.type)
                    .append(",\"ts\":").append(m.ts)
                    .append(",\"time\":\"").append(Model.fullTime(m.ts)).append("\"}");
        }
        s.append("]}");
        write(out, s.toString().getBytes("UTF-8"));
    }

    // ---------------- CSV ----------------

    private static void csv(List<Model.Msg> list, File out) throws Exception {
        StringBuilder s = new StringBuilder(1 << 16);
        s.append("会话,发送者,时间,类型,内容\r\n");
        for (Model.Msg m : list) {
            s.append(qc(m.chat)).append(',')
                    .append(qc(m.sender == null ? "" : m.sender)).append(',')
                    .append(Model.fullTime(m.ts)).append(',')
                    .append(Model.typeName(m.type)).append(',')
                    .append(qc(m.content)).append("\r\n");
        }
        byte[] body = s.toString().getBytes("UTF-8");
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] all = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, all, 0, bom.length);
        System.arraycopy(body, 0, all, bom.length, body.length);
        write(out, all);
    }

    // ---------------- XLSX ----------------

    private static void xlsx(List<Model.Msg> list, File out) throws Exception {
        ZipOutputStream z = new ZipOutputStream(new java.io.BufferedOutputStream(new FileOutputStream(out)));

        put(z, "[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                        + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                        + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                        + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                        + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                        + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                        + "</Types>");

        put(z, "_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                        + "</Relationships>");

        put(z, "xl/workbook.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                        + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                        + "<sheets><sheet name=\"聊天记录\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");

        put(z, "xl/_rels/workbook.xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                        + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                        + "</Relationships>");

        put(z, "xl/styles.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                        + "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"宋体\"/></font></fonts>"
                        + "<fills count=\"1\"><fill><patternFill patternType=\"none\"/></fill></fills>"
                        + "<borders count=\"1\"><border/></borders>"
                        + "<cellStyleXfs count=\"1\"><xf/></cellStyleXfs>"
                        + "<cellXfs count=\"1\"><xf xfId=\"0\"/></cellXfs>"
                        + "</styleSheet>");

        StringBuilder rows = new StringBuilder(1 << 16);
        rows.append(rowXml(1, new String[]{"会话", "发送者", "时间", "类型", "内容"}));
        int r = 2;
        for (Model.Msg m : list) {
            rows.append(rowXml(r++, new String[]{
                    m.chat,
                    m.sender == null ? "" : m.sender,
                    Model.fullTime(m.ts),
                    Model.typeName(m.type),
                    m.content
            }));
        }
        put(z, "xl/worksheets/sheet1.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                        + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                        + "<cols><col min=\"1\" max=\"1\" width=\"22\" customWidth=\"1\"/>"
                        + "<col min=\"2\" max=\"2\" width=\"16\" customWidth=\"1\"/>"
                        + "<col min=\"3\" max=\"3\" width=\"20\" customWidth=\"1\"/>"
                        + "<col min=\"4\" max=\"4\" width=\"8\" customWidth=\"1\"/>"
                        + "<col min=\"5\" max=\"5\" width=\"70\" customWidth=\"1\"/></cols>"
                        + "<sheetData>" + rows + "</sheetData></worksheet>");

        z.finish();
        z.close();
    }

    private static String rowXml(int r, String[] cells) {
        StringBuilder s = new StringBuilder();
        s.append("<row r=\"").append(r).append("\">");
        char col = 'A';
        for (String c : cells) {
            if (c == null) c = "";
            s.append("<c r=\"").append(col).append(r).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                    .append(xml(c)).append("</t></is></c>");
            col++;
        }
        s.append("</row>");
        return s.toString();
    }

    private static void put(ZipOutputStream z, String name, String content) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(content.getBytes("UTF-8"));
        z.closeEntry();
    }

    // ---------------- PDF ----------------

    private static void pdf(String chat, List<Model.Msg> list, File out) throws Exception {
        final int PW = 595, PH = 842, M = 44;

        Paint h1 = new Paint();
        h1.setAntiAlias(true);
        h1.setColor(0xFF111418);
        h1.setTextSize(17f);
        h1.setFakeBoldText(true);

        Paint meta = new Paint();
        meta.setAntiAlias(true);
        meta.setColor(0xFF6B7488);
        meta.setTextSize(9.5f);

        Paint who = new Paint();
        who.setAntiAlias(true);
        who.setColor(0xFF3C4A63);
        who.setTextSize(10.5f);
        who.setFakeBoldText(true);

        Paint body = new Paint();
        body.setAntiAlias(true);
        body.setColor(0xFF1B1F27);
        body.setTextSize(12f);

        PdfDocument doc = new PdfDocument();
        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(PW, PH, 1).create();
        PdfDocument.Page page = doc.startPage(info);
        Canvas c = page.getCanvas();
        float y = M + 6;

        c.drawText(chat == null ? "全部记录" : chat, M, y, h1);
        y += 18;
        c.drawText(list.size() + " 条 · 导出于 " + Model.fullTime(System.currentTimeMillis()), M, y, meta);
        y += 8;
        c.drawLine(M, y, PW - M, y, meta);
        y += 22;

        String lastDay = null;
        for (Model.Msg m : list) {
            String d = Model.day(m.ts);
            if (!d.equals(lastDay)) {
                if (y > PH - M - 40) {
                    doc.finishPage(page);
                    page = doc.startPage(info);
                    c = page.getCanvas();
                    y = M + 10;
                }
                c.drawText("— " + d + " —", M, y, meta);
                y += 16;
                lastDay = d;
            }

            String whoText = ((m.sender == null || m.sender.equals(m.chat)) ? m.chat : m.sender) + "  " + Model.hm(m.ts);
            if (y > PH - M - 34) {
                doc.finishPage(page);
                page = doc.startPage(info);
                c = page.getCanvas();
                y = M + 10;
            }
            c.drawText(whoText, M, y, who);
            y += 15;

            String rest = (m.content == null ? "" : m.content).replace('\r', ' ').replace('\n', ' ');
            int maxW = PW - M * 2;
            while (rest.length() > 0) {
                if (y > PH - M) {
                    doc.finishPage(page);
                    page = doc.startPage(info);
                    c = page.getCanvas();
                    y = M + 10;
                }
                int n = body.breakText(rest, true, maxW, null);
                if (n <= 0) n = 1;
                c.drawText(rest.substring(0, n), M, y, body);
                rest = rest.substring(n);
                y += 17;
            }
            y += 9;
        }

        doc.finishPage(page);
        FileOutputStream fos = new FileOutputStream(out);
        doc.writeTo(fos);
        fos.close();
        doc.close();
    }

    // ---------------- utils ----------------

    private static void write(File f, byte[] data) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        o.write(data);
        o.flush();
        o.close();
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String q(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder(s.length() + 8);
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
                    else b.append(ch);
            }
        }
        b.append('"');
        return b.toString();
    }

    private static String qc(String s) {
        if (s == null) return "";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private static String xml(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '&') b.append("&amp;");
            else if (ch == '<') b.append("&lt;");
            else if (ch == '>') b.append("&gt;");
            else if (ch == '"') b.append("&quot;");
            else if (ch == '\n') b.append("&#10;");
            else if (ch < 0x20 && ch != '\t') b.append(' ');
            else b.append(ch);
        }
        return b.toString();
    }

    private static void close(OutputStream o) {
        try {
            o.close();
        } catch (Throwable ignored) {
        }
    }
}
