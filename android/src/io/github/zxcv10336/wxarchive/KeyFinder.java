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
 * 从备份里翻线索，推老版本的 7 位密钥：md5(imei + uin)[:7]。
 *
 * 线索来源按可靠性排序：
 *   1. shared_prefs/auth_info_key_prefs.xml 里的 _auth_uin
 *   2. shared_prefs/system_config_prefs.xml 里的 imei / deviceid
 *   3. MicroMsg 下的 sysinfo.dat 之类二进制文件里偶然留存的号
 *   4. 兜底：任何 15 位数字当 IMEI、任何 5~12 位数字当 uin，全部拿去校验库（校验不过就丢）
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

    private static final Pattern NAMED_UIN = Pattern.compile(
            "name=\"([^\"]*uin[^\"]*)\"[^>]*?(?:value=\"([^\"]*)\"|>([^<]*)<)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern NAMED_DEVICE = Pattern.compile(
            "name=\"([^\"]*(?:imei|deviceid|android_id|device_id)[^\"]*)\"[^>]*?(?:value=\"([^\"]*)\"|>([^<]*)<)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern IMEI_LIKE = Pattern.compile("(?<!\\d)(\\d{15})(?!\\d)");
    private static final Pattern UIN_LIKE = Pattern.compile("(?i)(?:uin|_auth_uin|last_login_uin)[^0-9]{0,12}(\\d{5,12})");
    private static final Pattern ANY_NUM = Pattern.compile("(?<!\\d)(\\d{6,12})(?!\\d)");

    private static final int MAX_EACH = 12;

    public static Info scan(List<File> files) {
        Info info = new Info();
        for (File f : files) {
            String text = read(f);
            if (text == null || text.isEmpty()) continue;
            info.files.add(f.getName());
            String lower = f.getName().toLowerCase();

            if (lower.endsWith(".xml")) {
                collectNamed(NAMED_UIN, text, info.uins);
                collectNamed(NAMED_DEVICE, text, info.devices);
            }
            // 二进制里也扫一遍：老版本 sysinfo.dat 会留 IMEI
            Matcher m = IMEI_LIKE.matcher(text);
            while (m.find() && info.devices.size() < MAX_EACH) info.devices.add(m.group(1));
            m = UIN_LIKE.matcher(text);
            while (m.find() && info.uins.size() < MAX_EACH) info.uins.add(m.group(1));
        }
        return info;
    }

    /** 候选密钥：uin × (imei / deviceid)，手填的 IMEI 排最前 */
    public static List<String> candidates(Info info, String manualImei) {
        List<String> out = new ArrayList<String>();
        List<String> devices = new ArrayList<String>();
        if (manualImei != null && !manualImei.trim().isEmpty()) {
            String m = manualImei.trim().replaceAll("[^0-9a-zA-Z]", "");
            if (!m.isEmpty()) devices.add(m);
        }
        devices.addAll(info.devices);
        for (String uin : info.uins) {
            for (String dev : devices) {
                String k = SqlCipher.legacyKey(dev, uin);
                if (k != null && !out.contains(k)) out.add(k);
                if (out.size() >= 300) return out;
            }
        }
        return out;
    }

    /** 连 uin 都没有时，把任意 6~12 位数字都当 uin 试（靠库校验兜底） */
    public static List<String> blindCandidates(List<File> files, String manualImei) {
        Set<String> nums = new LinkedHashSet<String>();
        for (File f : files) {
            String text = read(f);
            if (text == null) continue;
            Matcher m = ANY_NUM.matcher(text);
            while (m.find() && nums.size() < MAX_EACH) nums.add(m.group(1));
        }
        Info info = new Info();
        info.uins.addAll(nums);
        if (manualImei != null) info.devices.add(manualImei.trim());
        return candidates(info, manualImei);
    }

    private static void collectNamed(Pattern p, String text, Set<String> out) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            String v = m.group(2) != null ? m.group(2) : m.group(3);
            if (v == null) continue;
            v = v.trim();
            if (v.isEmpty() || v.length() > 32) continue;
            if (v.matches("\\d{4,20}") || v.matches("[0-9a-fA-F]{8,20}")) {
                if (out.size() < MAX_EACH) out.add(v);
            }
        }
    }

    private static String read(File f) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            int n = (int) Math.min(f.length(), 256 * 1024);
            byte[] buf = new byte[n];
            int off = 0;
            while (off < n) {
                int r = in.read(buf, off, n - off);
                if (r <= 0) break;
                off += r;
            }
            // 二进制里 ASCII 数字与属性名同样能取到，所以按 Latin-1 读，不做多字节解码
            return new String(buf, 0, off, "ISO-8859-1");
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
