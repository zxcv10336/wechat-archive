package io.github.zxcv10336.wxarchive;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {
    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("prefs", Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context c) {
        return sp(c).getBoolean("enabled", true);
    }

    public static void setEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("enabled", v).apply();
    }

    /** 屏蔽关键词，逗号分隔；命中即不落库 */
    public static String blockKeywords(Context c) {
        return sp(c).getString("block", "");
    }

    public static void setBlockKeywords(Context c, String v) {
        sp(c).edit().putString("block", v).apply();
    }

    /** 上次成功解密用过的密钥，下次自动填入 */
    public static String lastKey(Context c) {
        return sp(c).getString("last_key", "");
    }

    public static void setLastKey(Context c, String v) {
        sp(c).edit().putString("last_key", v).apply();
    }

    public static boolean isBlocked(Context c, String content) {
        String raw = blockKeywords(c);
        if (raw == null || raw.trim().isEmpty() || content == null) return false;
        String[] parts = raw.split("[,，]");
        for (String p : parts) {
            String k = p.trim();
            if (!k.isEmpty() && content.contains(k)) return true;
        }
        return false;
    }
}
