"""
微信 PC 端数据库结构适配。

3.x 和 4.x 的表名/字段名完全不一样，而且每个小版本还可能微调。
所以这里不写死表名，全部靠 PRAGMA table_info 现场探测列名，
再用候选名匹配，尽量做到换版本还能跑。

归一化后的每条消息：{chat, sender, content, type, ts}
"""

import hashlib
import os
import re
import sqlite3

CONTENT_COLS = ("StrContent", "message_content", "content", "msgContent", "msg_content")
TALKER_COLS = ("StrTalker", "str_talker", "talker", "talker_name", "username")
TIME_COLS = ("CreateTime", "create_time", "createTime", "timestamp", "msg_time", "sequence_time")
TYPE_COLS = ("Type", "local_type", "message_type", "type", "msg_type")
SENDER_COLS = ("real_sender_id", "sender_id", "from_id", "real_sender")
FORWARD_COLS = ("IsSender", "is_sender", "status")

APP_TITLE = re.compile(r"<title>(.*?)</title>", re.S)
XML_TAG = re.compile(r"<[^>]+>")
GROUP_PREFIX = re.compile(r"^([A-Za-z0-9_\-@.]{5,64})[：:]\n")

KIND = {
    1: "text", 3: "image", 34: "voice", 43: "video", 47: "sticker",
    42: "card", 48: "location", 49: "app", 10000: "system", 10002: "system", 10003: "system",
}


def connect(path):
    con = sqlite3.connect("file:%s?mode=ro" % path, uri=True)
    con.text_factory = lambda b: b.decode("utf-8", "replace")
    return con


def table_names(con):
    return [r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")]


def columns(con, table):
    return [r[1] for r in con.execute('PRAGMA table_info("%s")' % table)]


def pick(cols, candidates):
    low = {c.lower(): c for c in cols}
    for cand in candidates:
        if cand.lower() in low:
            return low[cand.lower()]
    return None


def is_4x(con):
    """4.x 用 Name2Id + 每会话一张 Msg_<md5> 表；3.x 是一张 MSG 表"""
    for t in table_names(con):
        if t.lower() == "name2id" or t.startswith("Msg_"):
            return True
    return False


def load_name2id(con):
    """4.x：rowid -> wxid"""
    mapping = {}
    for t in table_names(con):
        if t.lower() != "name2id":
            continue
        cols = columns(con, t)
        col = pick(cols, ("user_name", "username", "name"))
        if not col:
            continue
        try:
            for rid, name in con.execute('SELECT rowid, "%s" FROM "%s"' % (col, t)):
                if name:
                    mapping[int(rid)] = str(name)
        except Exception:
            continue
    return mapping


def own_wxid(db_path):
    """从路径里认出自己的 wxid（xwechat_files/wxid_xxx_abcd/db_storage/...）"""
    for part in os.path.abspath(db_path).replace("\\", "/").split("/"):
        if part.startswith("wxid_") and not part.lower().endswith(".db"):
            return part
    return None


def _md5map(names):
    m = {}
    for n in names:
        if not n:
            continue
        m[hashlib.md5(str(n).encode("utf-8")).hexdigest()] = str(n)
    return m


def decode_content(raw):
    """4.x 的长内容可能是 zstd 压缩的 BLOB，能解就解，不能解给占位"""
    if raw is None:
        return ""
    if isinstance(raw, str):
        return raw
    if isinstance(raw, (bytes, bytearray)):
        data = bytes(raw)
        try:
            import zlib
            return zlib.decompress(data).decode("utf-8", "replace")
        except Exception:
            pass
        try:
            import zstandard
            return zstandard.ZstdDecompressor().decompress(data, max_output_size=8 << 20).decode("utf-8", "replace")
        except Exception:
            pass
        for enc in ("utf-8", "gbk"):
            try:
                text = data.decode(enc)
                if text.strip():
                    return text
            except Exception:
                continue
        return "[压缩内容]"
    return str(raw)


def iter_messages_4x(db_path, contacts, log=print, origin=None):
    """4.x：遍历所有 Msg_ 表，real_sender_id 走 Name2Id 翻译"""
    con = connect(db_path)
    try:
        name2id = load_name2id(con)
        pool = set(name2id.values()) | set(contacts.keys()) | set(contacts.values())
        md5map = _md5map(pool)
        mine = own_wxid(origin or db_path)

        tables = [t for t in table_names(con) if t.startswith("Msg_")]
        if not tables:
            return
        log("  4.x 结构：%d 个会话表，Name2Id %d 条" % (len(tables), len(name2id)))
        unknown = 0
        for t in tables:
            suffix = t[4:].lower()
            chat_id = md5map.get(suffix)
            if not chat_id:
                chat_id = md5map.get(hashlib.md5(suffix.encode()).hexdigest())
            cols = columns(con, t)
            c_content = pick(cols, CONTENT_COLS)
            c_time = pick(cols, TIME_COLS)
            c_type = pick(cols, TYPE_COLS)
            c_sid = pick(cols, SENDER_COLS)
            c_comp = pick(cols, ("compress_content", "CompressContent", "compressed_content"))
            if not c_content or not c_time:
                continue
            if not chat_id:
                unknown += 1
                chat_id = "(未识别会话 %s)" % suffix

            sel = ['"%s"' % c_content, '"%s"' % c_time,
                   '"%s"' % c_type if c_type else "NULL",
                   '"%s"' % c_sid if c_sid else "NULL",
                   '"%s"' % c_comp if c_comp else "NULL"]
            sql = 'SELECT %s FROM "%s" ORDER BY "%s"' % (", ".join(sel), t, c_time)
            try:
                rows = list(con.execute(sql))
            except Exception:
                continue

            for raw, ts, mtype, sid, comp in rows:
                try:
                    ts = int(ts or 0)
                except Exception:
                    ts = 0
                if ts and ts < 100000000000:
                    ts *= 1000

                kind = KIND.get(_to_int(mtype), "other")
                text = decode_content(raw)
                if not text and comp not in (None, ""):
                    text = decode_content(comp)

                sender = None
                if sid not in (None, ""):
                    try:
                        uname = name2id.get(int(sid))
                    except Exception:
                        uname = None
                    if uname:
                        sender = uname
                if mine and sender == mine:
                    sender = "我"
                elif sender is None:
                    sender = "我" if not mine else chat_id

                if mine and chat_id == mine:
                    chat_disp = "我"
                elif chat_id == "filehelper":
                    chat_disp = "文件传输助手"
                else:
                    chat_disp = contacts.get(chat_id, chat_id)
                if sender and sender != "我":
                    sender = contacts.get(sender, sender)

                content = render(kind, text)
                if not content:
                    continue
                yield {
                    "chat": chat_disp,
                    "sender": sender,
                    "content": content,
                    "type": kind,
                    "ts": ts,
                }
        if unknown:
            log("  注意：%d 个会话表没对上名字（通讯录缺失），已按哈希占位" % unknown)
    finally:
        con.close()


def sibling_shards(db_path):
    """同一目录下的分片库：message_0..N / MSG / MSG1..N"""
    base = os.path.dirname(os.path.abspath(db_path))
    name = os.path.basename(db_path).lower()
    out = [db_path]
    try:
        files = sorted(os.listdir(base))
    except OSError:
        return out
    if re.match(r"^message_\d+\.db$", name):
        for fn in files:
            if re.match(r"^message_\d+\.db$", fn.lower()):
                p = os.path.join(base, fn)
                if p not in out:
                    out.append(p)
    elif re.match(r"^msg\d*\.db$", name):
        for fn in files:
            if re.match(r"^msg\d*\.db$", fn.lower()):
                p = os.path.join(base, fn)
                if p not in out:
                    out.append(p)
    return out


def find_message_table(con):
    """找消息主表：要求同时具备内容列和时间列"""
    best = None
    best_rows = -1
    for t in table_names(con):
        if t.startswith("sqlite_"):
            continue
        try:
            cols = columns(con, t)
        except Exception:
            continue
        if not pick(cols, CONTENT_COLS):
            continue
        if not pick(cols, TIME_COLS):
            continue
        try:
            n = con.execute('SELECT COUNT(*) FROM "%s"' % t).fetchone()[0]
        except Exception:
            continue
        if n > best_rows:
            best, best_rows = t, n
    return best, best_rows


def load_name_map(con):
    """
    建立 id -> 名字 的映射。
    4.x 用 Name2Id(或类似表) 把自增 id 映射成 wxid；
    3.x 直接用 Contact 表。
    """
    mapping = {}
    for t in table_names(con):
        low = t.lower()
        if low in ("name2id", "name_2_id", "str_talker", "talker"):
            try:
                cols = columns(con, t)
                col = pick(cols, ("user_name", "username", "name", "str_talker"))
                if not col:
                    continue
                for rid, name in con.execute('SELECT rowid, "%s" FROM "%s"' % (col, t)):
                    if name:
                        mapping[int(rid)] = str(name)
            except Exception:
                continue
    return mapping


def load_contacts(db_path):
    """从同目录/上层目录的通讯录库里取 显示名，尽量找得到"""
    result = {}
    base = os.path.dirname(os.path.abspath(db_path))
    candidates = [db_path]
    probe = base
    for _ in range(4):
        candidates.append(os.path.join(probe, "contact.db"))
        candidates.append(os.path.join(probe, "contact", "contact.db"))
        candidates.append(os.path.join(probe, "Contact", "contact.db"))
        probe = os.path.dirname(probe)
        if probe in ("", "/") or probe == base:
            break
    for path in candidates:
        if not os.path.isfile(path):
            continue
        try:
            con = connect(path)
        except Exception:
            continue
        try:
            for t in table_names(con):
                cols = columns(con, t)
                user = pick(cols, ("UserName", "user_name", "username"))
                if not user:
                    continue
                remark = pick(cols, ("Remark", "remark"))
                nick = pick(cols, ("NickName", "nick_name", "nickname"))
                alias = pick(cols, ("Alias", "alias"))
                sel = ', '.join('"%s"' % c for c in (user, remark, nick, alias) if c)
                for row in con.execute('SELECT %s FROM "%s"' % (sel, t)):
                    vals = list(row) + [None] * 4
                    uid = vals[0]
                    if not uid or uid in result:
                        continue
                    name = None
                    for v in vals[1:4]:
                        if v:
                            name = str(v)
                            break
                    if name:
                        result[str(uid)] = name
        except Exception:
            pass
        finally:
            con.close()
    return result


def render(kind, raw):
    """把库里的原始内容转成人能读的一行文字"""
    raw = raw or ""
    if kind == "text":
        return raw.strip()
    if kind == "image":
        return "[图片]"
    if kind == "voice":
        return "[语音]"
    if kind == "video":
        return "[视频]"
    if kind == "sticker":
        return "[表情]"
    if kind == "card":
        return "[名片]"
    if kind == "location":
        return "[位置]"
    if kind == "system":
        text = XML_TAG.sub("", raw).strip()
        return ("[系统] " + text) if text else "[系统消息]"
    if kind == "app":
        m = APP_TITLE.search(raw)
        if m:
            title = XML_TAG.sub("", m.group(1)).strip()
            if title:
                return "[链接] " + title
        return "[链接/文件]"
    text = XML_TAG.sub("", raw).strip()
    return text or "[消息]"


def iter_messages(db_path, log=print, origin=None):
    """
    产出归一化消息 dict。origin 传原始的加密库路径：解密副本挪到了 work/，
    靠它才能认出自己的 wxid 和上层 contact.db。
    """
    ref = origin or db_path
    con = connect(db_path)
    try:
        four = is_4x(con)
    finally:
        con.close()
    if four:
        for m in iter_messages_4x(db_path, load_contacts(ref), log=log, origin=ref):
            yield m
        return

    con = connect(db_path)
    try:
        table, rows = find_message_table(con)
        if not table:
            raise RuntimeError("这个库里找不到消息表，可能不是消息库")

        cols = columns(con, table)
        c_content = pick(cols, CONTENT_COLS)
        c_talker = pick(cols, TALKER_COLS)
        c_time = pick(cols, TIME_COLS)
        c_type = pick(cols, TYPE_COLS)
        c_sender = pick(cols, SENDER_COLS)
        c_fwd = pick(cols, FORWARD_COLS)

        name_map = load_name_map(con)
        contacts = load_contacts(ref)

        log("  消息表 %s，共 %d 行" % (table, rows))
        log("  字段: 内容=%s 会话=%s 时间=%s 类型=%s 发送者=%s" % (c_content, c_talker, c_time, c_type, c_sender))

        exprs = ['"%s"' % c_content, '"%s"' % c_time]
        for c in (c_talker, c_type, c_sender, c_fwd):
            exprs.append('"%s"' % c if c else "NULL")
        sql = 'SELECT %s FROM "%s" ORDER BY "%s"' % (", ".join(exprs), table, c_time)

        for row in con.execute(sql):
            raw = row[0]
            ts = row[1] or 0
            talker_raw = row[2]
            mtype = row[3]
            sender_raw = row[4]
            is_sender = row[5]

            try:
                ts = int(ts)
            except Exception:
                ts = 0
            if ts and ts < 100000000000:
                ts *= 1000

            kind = KIND.get(mtype if isinstance(mtype, int) else _to_int(mtype), "other")

            chat = str(talker_raw) if talker_raw else ""
            if chat.isdigit():
                chat = name_map.get(int(chat), chat)

            sender = None
            if sender_raw not in (None, ""):
                if isinstance(sender_raw, int) or (isinstance(sender_raw, str) and sender_raw.isdigit()):
                    sender = name_map.get(int(sender_raw))
                else:
                    sender = str(sender_raw)

            text = raw if isinstance(raw, str) else str(raw or "")

            # 3.x 群里正文前面带 "发送者wxid:\n"
            if chat.endswith("@chatroom") and text:
                m = GROUP_PREFIX.match(text)
                if m:
                    if not sender:
                        gid = m.group(1)
                        sender = contacts.get(gid, name_map.get(gid, gid))
                    text = text[m.end():]

            if is_sender in (1, "1", True):
                sender = "我"
            elif not sender and not (chat or "").endswith("@chatroom"):
                sender = chat

            if sender and sender in contacts:
                sender = contacts[sender]
            if chat in contacts:
                chat = contacts[chat]

            content = render(kind, text)
            if not content:
                continue

            yield {
                "chat": chat or "(未知会话)",
                "sender": sender,
                "content": content,
                "type": kind,
                "ts": ts,
            }
    finally:
        con.close()


def _to_int(v):
    try:
        return int(v)
    except Exception:
        return -1


def dbs_in(folder, depth=3):
    """给定文件夹里所有 .db，消息库优先、体积降序"""
    base = os.path.abspath(folder)
    out = []
    for root, dirs, files in os.walk(base):
        level = root[len(base):].count(os.sep)
        if level >= depth:
            dirs[:] = []
        for fn in files:
            if not fn.lower().endswith(".db"):
                continue
            path = os.path.join(root, fn)
            low = fn.lower()
            score = 0
            if low.startswith("message_") or low.startswith("msg"):
                score = 1
            try:
                size = os.path.getsize(path)
            except OSError:
                continue
            out.append((score, size, path))
    out.sort(key=lambda x: (-x[0], -x[1]))
    return [(p, s) for _, s, p in out]


def discover_dbs():
    """在常见安装位置找微信消息库"""
    home = os.path.expanduser("~")
    roots = [
        os.path.join(home, "Documents", "WeChat Files"),
        os.path.join(home, "Documents", "xwechat_files"),
        os.path.join(home, "Documents", "WeChat Files", "All Users"),
        "D:\\WeChat Files",
        "E:\\WeChat Files",
    ]
    found = []
    for root in roots:
        if not os.path.isdir(root):
            continue
        for dirpath, dirnames, filenames in os.walk(root):
            for fn in filenames:
                if not fn.lower().endswith(".db"):
                    continue
                low = fn.lower()
                if low.startswith("msg") or low.startswith("message_") or low == "message.db":
                    p = os.path.join(dirpath, fn)
                    try:
                        size = os.path.getsize(p)
                    except OSError:
                        size = 0
                    if size > 1024:
                        found.append((p, size))
    found.sort(key=lambda x: -x[1])
    return found
