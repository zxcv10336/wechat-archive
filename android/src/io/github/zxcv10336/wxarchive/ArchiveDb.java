package io.github.zxcv10336.wxarchive;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public class ArchiveDb extends SQLiteOpenHelper {

    public static final int TYPE_TEXT = 0;
    public static final int TYPE_IMAGE = 1;
    public static final int TYPE_VOICE = 2;
    public static final int TYPE_VIDEO = 3;
    public static final int TYPE_FILE = 4;
    public static final int TYPE_OTHER = 5;

    private static ArchiveDb INSTANCE;

    public static synchronized ArchiveDb get(Context ctx) {
        if (INSTANCE == null) INSTANCE = new ArchiveDb(ctx.getApplicationContext());
        return INSTANCE;
    }

    private final Context app;

    private ArchiveDb(Context ctx) {
        super(ctx, "archive.db", null, 1);
        this.app = ctx.getApplicationContext();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE chats(name TEXT PRIMARY KEY, is_group INTEGER DEFAULT 0, last_ts INTEGER DEFAULT 0, cnt INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE messages(_id INTEGER PRIMARY KEY AUTOINCREMENT, chat TEXT NOT NULL, sender TEXT, content TEXT, type INTEGER DEFAULT 0, ts INTEGER, fp TEXT)");
        db.execSQL("CREATE INDEX idx_msg_chat ON messages(chat, ts)");
        db.execSQL("CREATE INDEX idx_msg_fp ON messages(fp, ts)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    }

    private static String fp(String chat, String sender, String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            String raw = (chat == null ? "" : chat) + "\u0001" + (sender == null ? "" : sender) + "\u0001" + (content == null ? "" : content);
            byte[] b = md.digest(raw.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf((chat + sender + content).hashCode());
        }
    }

    /**
     * 写入一条消息；重复（同会话同发送者同内容且时间相近）返回 false
     */
    public boolean insert(String chat, boolean group, String sender, String content, long ts) {
        if (chat == null) return false;
        chat = chat.trim();
        if (chat.isEmpty()) return false;
        if (content == null) content = "";
        content = content.trim();
        if (content.isEmpty()) return false;
        if (content.length() > 4000) content = content.substring(0, 4000);
        if (sender != null) {
            sender = sender.trim();
            if (sender.isEmpty()) sender = null;
        }
        if (ts <= 0) ts = System.currentTimeMillis();
        if (Prefs.isBlocked(app, content)) return false;

        int type = Model.detectType(content);
        SQLiteDatabase db = getWritableDatabase();
        String f = fp(chat, sender, content);

        Cursor c = db.rawQuery("SELECT _id FROM messages WHERE fp=? AND ts BETWEEN ? AND ? LIMIT 1",
                new String[]{f, String.valueOf(ts - 300000L), String.valueOf(ts + 300000L)});
        boolean dup = c.moveToFirst();
        c.close();
        if (dup) return false;

        ContentValues v = new ContentValues();
        v.put("chat", chat);
        v.put("sender", sender);
        v.put("content", content);
        v.put("type", type);
        v.put("ts", ts);
        v.put("fp", f);
        long id = db.insert("messages", null, v);
        if (id < 0) return false;

        ContentValues cv = new ContentValues();
        cv.put("name", chat);
        cv.put("is_group", group ? 1 : 0);
        cv.put("last_ts", ts);
        db.insertWithOnConflict("chats", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
        db.execSQL("UPDATE chats SET last_ts=?, cnt=cnt+1, is_group=MAX(is_group,?) WHERE name=?",
                new Object[]{ts, group ? 1 : 0, chat});
        return true;
    }

    public List<Model.Chat> chats() {
        List<Model.Chat> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery(
                "SELECT c.name, c.is_group, c.last_ts, c.cnt, " +
                        "(SELECT m.content FROM messages m WHERE m.chat=c.name ORDER BY m.ts DESC LIMIT 1) " +
                        "FROM chats c WHERE c.cnt>0 ORDER BY c.last_ts DESC", null);
        while (c.moveToNext()) {
            Model.Chat ch = new Model.Chat();
            ch.name = c.getString(0);
            ch.group = c.getInt(1) == 1;
            ch.lastTs = c.getLong(2);
            ch.cnt = c.getInt(3);
            ch.preview = c.isNull(4) ? "" : c.getString(4);
            out.add(ch);
        }
        c.close();
        return out;
    }

    public List<Model.Msg> messages(String chat) {
        List<Model.Msg> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery("SELECT _id, chat, sender, content, type, ts FROM messages WHERE chat=? ORDER BY ts ASC, _id ASC",
                new String[]{chat});
        while (c.moveToNext()) out.add(read(c));
        c.close();
        return out;
    }

    public List<Model.Msg> allMessages() {
        List<Model.Msg> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery("SELECT _id, chat, sender, content, type, ts FROM messages ORDER BY chat ASC, ts ASC, _id ASC", null);
        while (c.moveToNext()) out.add(read(c));
        c.close();
        return out;
    }

    private Model.Msg read(Cursor c) {
        Model.Msg m = new Model.Msg();
        m.id = c.getLong(0);
        m.chat = c.getString(1);
        m.sender = c.isNull(2) ? null : c.getString(2);
        m.content = c.isNull(3) ? "" : c.getString(3);
        m.type = c.getInt(4);
        m.ts = c.getLong(5);
        return m;
    }

    /** {会话数, 消息数, 今日数} */
    public int[] stats() {
        int[] r = new int[3];
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.rawQuery("SELECT COUNT(*) FROM chats WHERE cnt>0", null);
        if (c.moveToFirst()) r[0] = c.getInt(0);
        c.close();
        c = db.rawQuery("SELECT COUNT(*) FROM messages", null);
        if (c.moveToFirst()) r[1] = c.getInt(0);
        c.close();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        c = db.rawQuery("SELECT COUNT(*) FROM messages WHERE ts>=?", new String[]{String.valueOf(cal.getTimeInMillis())});
        if (c.moveToFirst()) r[2] = c.getInt(0);
        c.close();
        return r;
    }

    public void clearAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("DELETE FROM messages");
        db.execSQL("DELETE FROM chats");
    }

    /** 批量导入时包一个事务，避免几万条逐条提交 */
    public void beginBulk() {
        getWritableDatabase().beginTransaction();
    }

    public void endBulk(boolean success) {
        SQLiteDatabase db = getWritableDatabase();
        if (success) db.setTransactionSuccessful();
        db.endTransaction();
    }

    public int bulkInsert(List<Model.Msg> list) {
        int n = 0;
        for (Model.Msg m : list) {
            if (insert(m.chat, false, m.sender, m.content, m.ts)) n++;
        }
        return n;
    }
}
