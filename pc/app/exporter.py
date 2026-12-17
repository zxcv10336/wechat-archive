"""导出为 HTML / JSON / CSV / XLSX / PDF"""

import datetime
import html as html_mod
import json
import os
import re
import zipfile

TYPE_CN = {
    "text": "文字", "image": "图片", "voice": "语音", "video": "视频",
    "sticker": "表情", "card": "名片", "location": "位置",
    "app": "链接", "system": "系统", "other": "其他",
}

SAFE = re.compile(r'[\\/:*?"<>|\r\n]')


def _time(ts):
    try:
        return datetime.datetime.fromtimestamp(ts / 1000).strftime("%Y-%m-%d %H:%M:%S")
    except Exception:
        return ""


def _day(ts):
    try:
        return datetime.datetime.fromtimestamp(ts / 1000).strftime("%Y-%m-%d")
    except Exception:
        return "未知日期"


def _base(outdir, chat):
    name = SAFE.sub("_", chat or "全部记录")[:40]
    stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    os.makedirs(outdir, exist_ok=True)
    return os.path.join(outdir, "%s-%s" % (name, stamp))


def to_json(msgs, outdir, chat=None):
    path = _base(outdir, chat) + ".json"
    payload = {
        "app": "wxarchive",
        "schema": 1,
        "chat": chat,
        "exportedAt": datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "count": len(msgs),
        "messages": [
            {
                "chat": m["chat"],
                "sender": m.get("sender"),
                "content": m["content"],
                "type": _type_id(m["type"]),
                "ts": m["ts"],
                "time": _time(m["ts"]),
            }
            for m in msgs
        ],
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(payload, f, ensure_ascii=False, indent=1)
    return path


def _type_id(kind):
    return {"text": 0, "image": 1, "voice": 2, "video": 3, "app": 4, "other": 5}.get(kind, 5)


def to_csv(msgs, outdir, chat=None):
    import csv

    path = _base(outdir, chat) + ".csv"
    with open(path, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f)
        w.writerow(["会话", "发送者", "时间", "类型", "内容"])
        for m in msgs:
            w.writerow([m["chat"], m.get("sender") or "", _time(m["ts"]), TYPE_CN.get(m["type"], "其他"), m["content"]])
    return path


def to_html(msgs, outdir, chat=None):
    path = _base(outdir, chat) + ".html"
    title = html_mod.escape(chat or "全部记录")
    css = """
*{box-sizing:border-box}body{margin:0;background:#f4f5f7;color:#1b1f27;
font:15px/1.7 -apple-system,'PingFang SC','Microsoft YaHei',sans-serif}
.head{position:sticky;top:0;background:#fff;border-bottom:1px solid #e2e5ea;padding:14px 20px;z-index:9}
.head h1{margin:0;font-size:17px}.head p{margin:4px 0 0;color:#8b93a5;font-size:12px}
.wrap{max-width:860px;margin:0 auto;padding:16px 18px 70px}
.day{margin:24px 0 10px;color:#8b93a5;font-size:12px;text-align:center}
.m{margin-bottom:13px}.who{font-size:12px;color:#8b93a5;margin-bottom:4px}
.b{display:inline-block;max-width:100%;background:#fff;border:1px solid #e2e5ea;border-radius:10px;
padding:9px 13px;white-space:pre-wrap;word-break:break-word}
.t{display:block;margin-top:4px;font-size:11px;color:#b4bbc9}
.media{color:#4c8dff}
"""
    parts = [
        "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">",
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">",
        "<title>%s</title><style>%s</style></head><body>" % (title, css),
        "<div class=\"head\"><h1>%s</h1><p>%d 条 · 导出于 %s</p></div><div class=\"wrap\">"
        % (title, len(msgs), datetime.datetime.now().strftime("%Y-%m-%d %H:%M")),
    ]
    last = None
    for m in msgs:
        d = _day(m["ts"])
        if d != last:
            parts.append("<div class=\"day\">%s</div>" % d)
            last = d
        who = m.get("sender") or m["chat"]
        body = html_mod.escape(m["content"])
        if m["type"] in ("text", "system"):
            cls = ""
        else:
            cls = " media"
        parts.append(
            "<div class=\"m\"><div class=\"who\">%s</div><div class=\"b%s\">%s</div>"
            "<span class=\"t\">%s</span></div>"
            % (html_mod.escape(who), cls, body, _time(m["ts"])[11:16])
        )
    parts.append("</div></body></html>")
    with open(path, "w", encoding="utf-8") as f:
        f.write("".join(parts))
    return path


def _xml(s):
    return (str(s).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace('"', "&quot;").replace("\n", "&#10;"))


def to_xlsx(msgs, outdir, chat=None):
    path = _base(outdir, chat) + ".xlsx"
    rows = ['<row r="1">' + "".join(
        '<c r="%s1" t="inlineStr"><is><t>%s</t></is></c>' % (col, _xml(v))
        for col, v in zip("ABCDE", ["会话", "发送者", "时间", "类型", "内容"])) + "</row>"]
    for i, m in enumerate(msgs, start=2):
        vals = [m["chat"], m.get("sender") or "", _time(m["ts"]), TYPE_CN.get(m["type"], "其他"), m["content"]]
        cells = "".join('<c r="%s%d" t="inlineStr"><is><t xml:space="preserve">%s</t></is></c>'
                        % (col, i, _xml(v)) for col, v in zip("ABCDE", vals))
        rows.append('<row r="%d">%s</row>' % (i, cells))

    sheet = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
             '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
             '<cols><col min="1" max="1" width="22" customWidth="1"/><col min="2" max="2" width="16" customWidth="1"/>'
             '<col min="3" max="3" width="20" customWidth="1"/><col min="4" max="4" width="8" customWidth="1"/>'
             '<col min="5" max="5" width="70" customWidth="1"/></cols>'
             "<sheetData>" + "".join(rows) + "</sheetData></worksheet>")

    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml",
                   '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                   '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                   '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                   '<Default Extension="xml" ContentType="application/xml"/>'
                   '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
                   '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
                   "</Types>")
        z.writestr("_rels/.rels",
                   '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                   '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                   '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>'
                   "</Relationships>")
        z.writestr("xl/workbook.xml",
                   '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                   '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" '
                   'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">'
                   '<sheets><sheet name="聊天记录" sheetId="1" r:id="rId1"/></sheets></workbook>')
        z.writestr("xl/_rels/workbook.xml.rels",
                   '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                   '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                   '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>'
                   "</Relationships>")
        z.writestr("xl/worksheets/sheet1.xml", sheet)
    return path


FONT_CANDIDATES = [
    (r"C:\Windows\Fonts\msyh.ttc", "MSYH"),
    (r"C:\Windows\Fonts\msyh.ttf", "MSYH"),
    (r"C:\Windows\Fonts\simsun.ttc", "SimSun"),
    (r"C:\Windows\Fonts\simhei.ttf", "SimHei"),
]


def to_pdf(msgs, outdir, chat=None):
    from reportlab.lib.pagesizes import A4
    from reportlab.pdfbase import pdfmetrics
    from reportlab.pdfbase.ttfonts import TTFont
    from reportlab.pdfgen import canvas

    font_name = None
    for path, name in FONT_CANDIDATES:
        if os.path.isfile(path):
            try:
                pdfmetrics.registerFont(TTFont(name, path, subfontIndex=0))
                font_name = name
                break
            except Exception:
                continue
    if not font_name:
        raise RuntimeError("没找到可用的中文字体（msyh/simsun），无法生成 PDF")

    path = _base(outdir, chat) + ".pdf"
    W, H = A4
    M = 44
    c = canvas.Canvas(path, pagesize=A4)
    c.setFont(font_name, 16)
    y = H - M
    c.drawString(M, y, chat or "全部记录")
    y -= 16
    c.setFont(font_name, 8)
    c.setFillGray(0.45)
    c.drawString(M, y, "%d 条 · 导出于 %s" % (len(msgs), datetime.datetime.now().strftime("%Y-%m-%d %H:%M")))
    c.setFillGray(0)
    y -= 20

    max_chars = 42
    for m in msgs:
        if y < M + 40:
            c.showPage()
            y = H - M
        c.setFont(font_name, 8.5)
        c.setFillGray(0.4)
        c.drawString(M, y, "%s  ·  %s" % (m.get("sender") or m["chat"], _time(m["ts"])))
        c.setFillGray(0)
        y -= 12
        c.setFont(font_name, 10.5)
        text = (m["content"] or "").replace("\r", " ").replace("\n", " ")
        while text:
            line, text = text[:max_chars], text[max_chars:]
            if y < M + 20:
                c.showPage()
                y = H - M
                c.setFont(font_name, 10.5)
            c.drawString(M, y, line)
            y -= 14
        y -= 6
    c.save()
    return path


EXPORTERS = {
    "html": to_html,
    "json": to_json,
    "csv": to_csv,
    "xlsx": to_xlsx,
    "pdf": to_pdf,
}
