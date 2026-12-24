package io.github.zxcv10336.wxarchive;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 读微信备份库：自动认表结构，把 wxid 换成通讯录里的昵称/备注。
 *
 * 3.x / 8.x 的安卓库基本是 message + rcontact 两张表；
 * 列名各版本有出入，所以全部现场探测，不写死。
 */
public class BackupReader {

    public interface Log {
        void log(String s);
    }

    public static class Result {
        public int chats;
        public int messages;
        public String schema = "";
    }

    private static final String[] CONTENT_COLS = {"content", "StrContent", "message_content", "msgContent"};
    private static final String[] TALKER_COLS = {"talker", "StrTalker", "talker_name", "username"};
    private static final String[] TIME_COLS = {"createTime", "CreateTime", "create_time", "timestamp"};
    private static final String[] TYPE_COLS = {"type", "Type", "local_type", "message_type"};
    private static final String[] SEND_COLS = {"isSend", "IsSender", "is_sender", "status"};

    private static final Log SILENT = new Log() {
        @Override
        public void log(String s) {
        }
    };

    public static Result importDb(Context ctx, File db, Log log) throws Exception {
        return importDb(ctx, db, null, log);
    }

    /**
     * @param preloaded 已经合好的「wxid → 名字」表（消息库和通讯录库分开时必须先合），可为 null
     */
    public static Result importDb(Context ctx, File db, Map<String, String> preloaded, Log log) throws Exception {
        Result result = new Result();

        SQLiteDatabase d = SQLiteDatabase.openDatabase(
                db.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
        try {
            List<String> tables = tables(d);
            if (tables.isEmpty()) throw new Exception("库里没有表，可能不是有效备份");

            Map<String, String> names = preloaded == null
                    ? new HashMap<String, String>()
                    : new HashMap<String, String>(preloaded);
            names.putAll(loadContacts(d, tables, log));

            String msgTable = pickMessageTable(d, tables);
            if (msgTable == null) throw new Exception("找不到消息表（message / MSG）");

            List<String> cols = columns(d, msgTable);
            String cContent = pick(cols, CONTENT_COLS);
            String cTalker = pick(cols, TALKER_COLS);
            String cTime = pick(cols, TIME_COLS);
            String cType = pick(cols, TYPE_COLS);
            String cSend = pick(cols, SEND_COLS);

            result.schema = msgTable + "(" + cTalker + "," + cContent + "," + cTime + ")";
            log.log("消息表：" + msgTable + "，" + count(d, msgTable) + " 行");

            String sql = "SELECT "
                    + q(cContent) + ", " + q(cTime) + ", "
                    + (cTalker == null ? "NULL" : q(cTalker)) + ", "
                    + (cType == null ? "NULL" : q(cType)) + ", "
                    + (cSend == null ? "NULL" : q(cSend))
                    + " FROM " + q(msgTable) + " ORDER BY " + q(cTime);

            ArchiveDb adb = ArchiveDb.get(ctx);
            Set<String> chats = new HashSet<String>();
            adb.beginBulk();
            boolean ok = false;
            Cursor c = null;
            try {
                c = d.rawQuery(sql, null);
                while (c.moveToNext()) {
                    String content = c.isNull(0) ? "" : c.getString(0);
                    long ts = c.isNull(1) ? 0 : c.getLong(1);
                    String talker = c.isNull(2) ? null : c.getString(2);
                    int type = c.isNull(3) ? 1 : c.getInt(3);
                    int isSend = c.isNull(4) ? 0 : c.getInt(4);

                    if (ts > 0 && ts < 100000000000L) ts *= 1000;
                    if (talker == null || talker.trim().isEmpty()) continue;

                    boolean group = talker.endsWith("@chatroom") || talker.contains("@im.chatroom");
                    String chatName = display(names, talker);

                    String sender;
                    if (isSend == 1 || isSend == 3) {
                        sender = "我";
                    } else if (group) {
                        sender = null;
                        int idx = content == null ? -1 : content.indexOf(":\n");
                        if (idx > 0 && idx < 64) {
                            String wxid = content.substring(0, idx);
                            sender = display(names, wxid);
                            content = content.substring(idx + 2);
                        }
                        if (sender == null) sender = chatName;
                    } else {
                        sender = chatName;
                    }

                    String text = render(type, content);
                    if (text == null || text.trim().isEmpty()) continue;

                    if (adb.insert(chatName, group, sender, text, ts)) {
                        result.messages++;
                        chats.add(chatName);
                    }
                }
                ok = true;
            } finally {
                if (c != null) c.close();
                adb.endBulk(ok);
            }
            result.chats = chats.size();
        } finally {
            d.close();
        }
        return result;
    }

    /** 只取通讯录，用来把分开的通讯录库和消息库拼起来 */
    public static Map<String, String> contacts(File db) {
        SQLiteDatabase d = null;
        try {
            d = SQLiteDatabase.openDatabase(db.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            return loadContacts(d, tables(d), SILENT);
        } catch (Throwable t) {
            return new HashMap<String, String>();
        } finally {
            if (d != null) d.close();
        }
    }

    /** 这个库能不能当消息库用 */
    public static boolean hasMessages(File db) {
        SQLiteDatabase d = null;
        try {
            d = SQLiteDatabase.openDatabase(db.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            return pickMessageTable(d, tables(d)) != null;
        } catch (Throwable t) {
            return false;
        } finally {
            if (d != null) d.close();
        }
    }

    // ------------------------------------------------------------------ 结构探测

    private static List<String> tables(SQLiteDatabase d) {
        List<String> out = new ArrayList<String>();
        Cursor c = d.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null);
        while (c.moveToNext()) {
            String n = c.getString(0);
            if (n != null && !n.startsWith("sqlite_")) out.add(n);
        }
        c.close();
        return out;
    }

    private static List<String> columns(SQLiteDatabase d, String table) {
        List<String> out = new ArrayList<String>();
        Cursor c = d.rawQuery("PRAGMA table_info(" + q(table) + ")", null);
        while (c.moveToNext()) out.add(c.getString(1));
        c.close();
        return out;
    }

    private static String pick(List<String> cols, String[] candidates) {
        for (String cand : candidates) {
            for (String c : cols) {
                if (c.equalsIgnoreCase(cand)) return c;
            }
        }
        return null;
    }

    private static String pickMessageTable(SQLiteDatabase d, List<String> tables) {
        String best = null;
        long bestScore = -1;
        for (String t : tables) {
            List<String> cols = columns(d, t);
            if (pick(cols, CONTENT_COLS) == null) continue;
            if (pick(cols, TIME_COLS) == null) continue;
            long n = count(d, t);
            boolean looksLikeMsg = t.equalsIgnoreCase("message") || t.equalsIgnoreCase("MSG")
                    || t.toLowerCase().startsWith("msg");
            long score = looksLikeMsg ? n + 1000000000L : n;
            if (score > bestScore) {
                bestScore = score;
                best = t;
            }
        }
        return best;
    }

    private static long count(SQLiteDatabase d, String table) {
        try {
            Cursor c = d.rawQuery("SELECT COUNT(*) FROM " + q(table), null);
            long n = c.moveToFirst() ? c.getLong(0) : 0;
            c.close();
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** rcontact / contact：username → 备注 > 昵称 > 别名 > username */
    private static Map<String, String> loadContacts(SQLiteDatabase d, List<String> tables, Log log) {
        Map<String, String> map = new HashMap<String, String>();
        for (String t : tables) {
            if (!t.equalsIgnoreCase("rcontact") && !t.equalsIgnoreCase("contact")
                    && !t.equalsIgnoreCase("stranger")) {
                continue;
            }
            List<String> cols = columns(d, t);
            String cUser = pick(cols, new String[]{"username", "UserName", "user_name"});
            if (cUser == null) continue;
            String cRemark = pick(cols, new String[]{"conRemark", "remark", "Remark"});
            String cNick = pick(cols, new String[]{"nickname", "NickName", "nick_name"});
            String cAlias = pick(cols, new String[]{"alias", "Alias"});

            String sql = "SELECT " + q(cUser) + ", "
                    + (cRemark == null ? "NULL" : q(cRemark)) + ", "
                    + (cNick == null ? "NULL" : q(cNick)) + ", "
                    + (cAlias == null ? "NULL" : q(cAlias))
                    + " FROM " + q(t);
            try {
                Cursor c = d.rawQuery(sql, null);
                while (c.moveToNext()) {
                    String user = c.isNull(0) ? null : c.getString(0);
                    if (user == null || user.isEmpty() || map.containsKey(user)) continue;
                    String remark = c.isNull(1) ? null : c.getString(1);
                    String nick = c.isNull(2) ? null : c.getString(2);
                    String alias = c.isNull(3) ? null : c.getString(3);
                    String name = firstNonEmpty(remark, nick, alias);
                    if (name != null) map.put(user, name);
                }
                c.close();
            } catch (Throwable t2) {
                log.log("读取通讯录表 " + t + " 失败：" + t2.getMessage());
            }
        }
        return map;
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return null;
    }

    private static String display(Map<String, String> names, String wxid) {
        if (wxid == null) return "(未知)";
        String n = names.get(wxid);
        if (n != null && !n.isEmpty()) return n;
        return wxid;
    }

    // ------------------------------------------------------------------ 内容

    private static String render(int type, String raw) {
        String content = raw == null ? "" : raw;
        switch (type) {
            case 1:
                return content;
            case 3:
                return "[图片]";
            case 34:
                return "[语音]";
            case 43:
                return "[视频]";
            case 47:
                return "[表情]";
            case 48:
                return "[位置]";
            case 42:
                return "[名片]";
            case 49: {
                String clean = stripXml(content).trim();
                return clean.isEmpty() ? "[链接/文件]" : "[链接] " + clean;
            }
            case 10000:
            case 10002:
            case 10003: {
                String clean = stripXml(content).trim();
                return clean.isEmpty() ? "[系统消息]" : "[系统] " + clean;
            }
            default: {
                String clean = stripXml(content).trim();
                return clean.isEmpty() ? "[消息]" : clean;
            }
        }
    }

    private static String stripXml(String s) {
        return s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ");
    }

    private static String q(String ident) {
        return "\"" + ident.replace("\"", "\"\"") + "\"";
    }
}
