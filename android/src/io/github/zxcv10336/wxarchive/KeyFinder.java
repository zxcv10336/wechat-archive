package io.github.zxcv10336.wxarchive;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从备份里翻线索：微信会把登录信息写在 shared_prefs/*.xml 里，
 * 其中 uin 一定在，老版本还能翻到 imei / deviceid。
 * 靠这两个值就能按老算法 md5(imei + uin)[:7] 推出 7 位密钥。
 */
public class KeyFinder {

    public static class Info {
        public final Set<String> uins = new LinkedHashSet<String>();
        public final Set<String> devices = new LinkedHashSet<String>();
        public final List<String> files = new ArrayList<String>();

        public boolean usable() {
            return !uins.isEmpty();
        }
    }

    // <int name="_auth_uin" value="123456789" /> / <string name="uin">123456789</string>
    private static final Pattern UIN = Pattern.compile(
            "name=\"([^\"]*uin[^\"]*)\"[^>]*?(?:value=\"([^\"]*)\"|>([^<]*)<)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DEVICE = Pattern.compile(
            "name=\"([^\"]*(?:imei|deviceid|android_id|device_id)[^\"]*)\"[^>]*?(?:value=\"([^\"]*)\"|>([^<]*)<)",
            Pattern.CASE_INSENSITIVE);

    public static Info scan(List<File> xmlFiles) {
        Info info = new Info();
        for (File f : xmlFiles) {
            String text = read(f);
            if (text == null || text.isEmpty()) continue;
            info.files.add(f.getName());
            collect(UIN, text, info.uins);
            collect(DEVICE, text, info.devices);
        }
        return info;
    }

    private static void collect(Pattern p, String text, Set<String> out) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            String v = m.group(2) != null ? m.group(2) : m.group(3);
            if (v == null) continue;
            v = v.trim();
            if (v.isEmpty() || v.length() > 32) continue;
            if (v.matches("\\d{4,20}") || v.matches("[0-9a-fA-F]{8,20}")) out.add(v);
        }
    }

    /** 候选密钥：uin × (imei / deviceid)，再加一版只有 uin 的兜底 */
    public static List<String> candidates(Info info, String manualImei) {
        List<String> out = new ArrayList<String>();
        List<String> devices = new ArrayList<String>(info.devices);
        if (manualImei != null && !manualImei.trim().isEmpty()) {
            devices.add(0, manualImei.trim());
        }
        for (String uin : info.uins) {
            for (String dev : devices) {
                String k = SqlCipher.legacyKey(dev, uin);
                if (k != null && !out.contains(k)) out.add(k);
            }
        }
        return out;
    }

    private static String read(File f) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[(int) Math.min(f.length(), 512 * 1024)];
            int off = 0;
            while (off < buf.length) {
                int r = in.read(buf, off, buf.length - off);
                if (r <= 0) break;
                off += r;
            }
            return new String(buf, 0, off, "UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
