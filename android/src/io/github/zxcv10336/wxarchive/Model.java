package io.github.zxcv10336.wxarchive;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class Model {

    public static class Chat {
        public String name;
        public boolean group;
        public long lastTs;
        public int cnt;
        public String preview;
    }

    public static class Msg {
        public long id;
        public String chat;
        public String sender;
        public String content;
        public int type;
        public long ts;
    }

    public static String typeName(int t) {
        switch (t) {
            case ArchiveDb.TYPE_IMAGE: return "图片";
            case ArchiveDb.TYPE_VOICE: return "语音";
            case ArchiveDb.TYPE_VIDEO: return "视频";
            case ArchiveDb.TYPE_FILE: return "文件";
            case ArchiveDb.TYPE_OTHER: return "其他";
            default: return "文字";
        }
    }

    public static String fullTime(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(ts));
    }

    public static String day(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(ts));
    }

    public static String hm(long ts) {
        return new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(ts));
    }

    /** 列表里显示的相对时间 */
    public static String listTime(long ts) {
        if (ts <= 0) return "";
        long now = System.currentTimeMillis();
        if (day(ts).equals(day(now))) return hm(ts);
        if (day(ts).equals(day(now - 86400000L))) return "昨天";
        return new SimpleDateFormat("MM-dd", Locale.CHINA).format(new Date(ts));
    }

    public static String safeName(String s) {
        if (s == null || s.trim().isEmpty()) return "记录";
        String r = s.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        if (r.length() > 40) r = r.substring(0, 40);
        return r;
    }

    /** 从通知正文推断消息类型 */
    public static int detectType(String content) {
        if (content == null) return ArchiveDb.TYPE_TEXT;
        String c = content.trim();
        if (c.startsWith("[图片]") || c.startsWith("[照片]")) return ArchiveDb.TYPE_IMAGE;
        if (c.startsWith("[语音]")) return ArchiveDb.TYPE_VOICE;
        if (c.startsWith("[视频]")) return ArchiveDb.TYPE_VIDEO;
        if (c.startsWith("[文件]")) return ArchiveDb.TYPE_FILE;
        if (c.startsWith("[") && c.endsWith("]")) return ArchiveDb.TYPE_OTHER;
        return ArchiveDb.TYPE_TEXT;
    }
}
