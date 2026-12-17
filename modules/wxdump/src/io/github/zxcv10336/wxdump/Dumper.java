package io.github.zxcv10336.wxdump;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import de.robv.android.xposed.AndroidAppHelper;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 拿到消息库实例后，把表里的行读出来，写成和手机端 App 兼容的 JSON。
 * 因为是在微信进程内、用微信自己的连接读，所以不需要密钥。
 */
public class Dumper {

    public static final String ACTION = "io.github.zxcv10336.wxdump.DUMP";

    private static Object db;
    private static String dbPath;
    private static boolean scheduled;
    private static boolean receiverReady;

    public static synchronized void offer(Object database, String path) {
        db = database;
        dbPath = path;
        registerReceiver();
        if (!scheduled) {
            scheduled = true;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(15000);
                    } catch (Throwable ignored) {
                    }
                    try {
                        dump();
                    } catch (Throwable t) {
                        XposedBridge.log("[wxdump] 自动导出失败: " + t);
                    }
                }
            }, "wxdump-auto").start();
        }
    }

    private static void registerReceiver() {
        if (receiverReady) return;
        try {
            Context ctx = AndroidAppHelper.currentApplication();
            if (ctx == null) return;
            BroadcastReceiver r = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                dump();
                            } catch (Throwable t) {
                                XposedBridge.log("[wxdump] 手动导出失败: " + t);
                            }
                        }
                    }).start();
                }
            };
            IntentFilter f = new IntentFilter(ACTION);
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    Method m = Context.class.getMethod("registerReceiver", BroadcastReceiver.class, IntentFilter.class, int.class);
                    m.invoke(ctx, r, f, 0x2); // RECEIVER_EXPORTED
                } catch (Throwable t) {
                    ctx.registerReceiver(r, f);
                }
            } else {
                ctx.registerReceiver(r, f);
            }
            receiverReady = true;
            XposedBridge.log("[wxdump] 已注册导出广播");
        } catch (Throwable t) {
            XposedBridge.log("[wxdump] 注册广播失败: " + t);
        }
    }

    public static void dump() throws Exception {
        if (db == null) throw new IllegalStateException("还没捕获到消息库，先把微信打开到聊天列表");

        String table = null;
        String[] cols = null;
        Cursor t = (Cursor) XposedHelpers.callMethod(db, "rawQuery",
                new Object[]{"select name from sqlite_master where type='table'", null});
        if (t != null) {
            while (t.moveToNext()) {
                String name = t.getString(0);
                if (name == null) continue;
                String lower = name.toLowerCase();
                if (lower.equals("message") || lower.equals("msg") || lower.startsWith("msg_")) {
                    table = name;
                    break;
                }
            }
            t.close();
        }
        if (table == null) throw new IllegalStateException("库里找不到消息表");

        StringBuilder json = new StringBuilder(1 << 20);
        json.append("{\"app\":\"wxarchive\",\"schema\":1,\"source\":\"xposed\",\"db\":\"");
        json.append(esc(dbPath));
        json.append("\",\"exportedAt\":\"").append(now()).append("\",\"messages\":[");

        String sql = "select talker, content, type, isSend, createTime from \"" + table + "\" order by createTime";
        Cursor c;
        try {
            c = (Cursor) XposedHelpers.callMethod(db, "rawQuery", new Object[]{sql, null});
        } catch (Throwable e) {
            throw new IllegalStateException("查询失败：" + e);
        }
        if (c == null) throw new IllegalStateException("查询返回空");

        int n = 0;
        while (c.moveToNext()) {
            String talker = safe(c, 0);
            String content = safe(c, 1);
            int type = intOf(c, 2);
            int isSend = intOf(c, 3);
            long ts = longOf(c, 4);
            if (ts < 100000000000L) ts *= 1000;
            if (content == null) content = "";

            String sender = isSend == 1 ? "我" : null;
            if (talker != null && talker.endsWith("@chatroom") && sender == null) {
                int idx = content.indexOf(":\n");
                if (idx > 0 && idx < 64) {
                    sender = content.substring(0, idx);
                    content = content.substring(idx + 2);
                }
            }

            if (n > 0) json.append(',');
            json.append("{\"chat\":\"").append(esc(talker))
                    .append("\",\"sender\":").append(sender == null ? "null" : "\"" + esc(sender) + "\"")
                    .append(",\"content\":\"").append(esc(render(type, content)))
                    .append("\",\"type\":").append(kindId(type))
                    .append(",\"ts\":").append(ts)
                    .append(",\"time\":\"").append(timeStr(ts)).append("\"}");
            n++;
        }
        c.close();
        json.append("],\"count\":").append(n).append("}");

        String name = "wxdump-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(new Date()) + ".json";
        String where = writeOut(name, json.toString());
        XposedBridge.log("[wxdump] 导出 " + n + " 条 → " + where);
    }

    // ------------------------------------------------------------------

    private static String safe(Cursor c, int i) {
        try {
            return c.isNull(i) ? null : c.getString(i);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int intOf(Cursor c, int i) {
        try {
            return c.getInt(i);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static long longOf(Cursor c, int i) {
        try {
            return c.getLong(i);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static int kindId(int type) {
        if (type == 1) return 0;
        if (type == 3) return 1;
        if (type == 34) return 2;
        if (type == 43) return 3;
        if (type == 49) return 4;
        return 5;
    }

    private static String render(int type, String content) {
        String clean = content == null ? "" : content.replaceAll("<[^>]+>", "").trim();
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
            case 49:
                return clean.isEmpty() ? "[链接/文件]" : "[链接] " + clean;
            case 10000:
            case 10002:
            case 10003:
                return "[系统] " + clean;
            default:
                return clean.isEmpty() ? "[消息]" : clean;
        }
    }

    private static String writeOut(String name, String content) throws Exception {
        Context ctx = AndroidAppHelper.currentApplication();
        byte[] data = content.getBytes("UTF-8");

        if (ctx != null && Build.VERSION.SDK_INT >= 29) {
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/wxdump");
                Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri != null) {
                    OutputStream os = ctx.getContentResolver().openOutputStream(uri);
                    if (os != null) {
                        os.write(data);
                        os.close();
                        return "Download/wxdump/" + name;
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log("[wxdump] MediaStore 写入失败: " + t);
            }
        }

        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "wxdump");
        if (!dir.exists() && !dir.mkdirs()) {
            if (ctx != null) dir = new File(ctx.getExternalFilesDir(null), "wxdump");
            if (dir == null || (!dir.exists() && !dir.mkdirs())) throw new IllegalStateException("无法创建输出目录");
        }
        File f = new File(dir, name);
        FileOutputStream o = new FileOutputStream(f);
        o.write(data);
        o.flush();
        o.close();
        return f.getAbsolutePath();
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
    }

    private static String timeStr(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(ts));
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (ch < 0x20) b.append(' ');
                    else b.append(ch);
            }
        }
        return b.toString();
    }
}
