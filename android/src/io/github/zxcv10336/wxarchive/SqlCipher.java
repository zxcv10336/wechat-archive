package io.github.zxcv10336.wxarchive;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * SQLCipher 页解密（纯 Java，不依赖任何原生库）。
 *
 * 微信的 .db 是整页密文，每页布局：
 *   [ 密文载荷 ][ IV(16) ][ HMAC(20/32/64) ][ 填充 ]
 * 存储长度 = page_size，末尾 reserve 字节为 IV + HMAC(+填充)。
 *
 * 支持两种密钥形态：
 *   1. 32 字节原始密钥（从内存/别处拿到的 64 位 hex）
 *   2. 老版本的 7 位字符串密钥（SQLCipher 口令模式，PBKDF2-HMAC-SHA1 迭代）
 */
public final class SqlCipher {

    public static final class Params {
        public final int pageSize;
        public final int reserve;
        public final String mac;   // SHA1 / SHA256 / SHA512
        public final int macLen;
        public final String label;

        Params(int pageSize, int reserve, String mac, String label) {
            this.pageSize = pageSize;
            this.reserve = reserve;
            this.mac = mac;
            this.macLen = "SHA1".equals(mac) ? 20 : ("SHA256".equals(mac) ? 32 : 64);
            this.label = label;
        }
    }

    public static final Params[] SETS = {
            new Params(4096, 48, "SHA1", "页4096 · SHA1 · 预留48"),
            new Params(4096, 80, "SHA512", "页4096 · SHA512 · 预留80"),
            new Params(4096, 48, "SHA256", "页4096 · SHA256 · 预留48"),
            new Params(4096, 80, "SHA256", "页4096 · SHA256 · 预留80"),
            new Params(1024, 48, "SHA1", "页1024 · SHA1 · 预留48"),
    };

    private static final int KEY_LEN = 32;

    // ---------------------------------------------------------------- 基础算法

    static byte[] pbkdf2(byte[] pass, byte[] salt, int iters, int dkLen, String macAlgo) throws Exception {
        Mac mac = Mac.getInstance("Hmac" + macAlgo);
        mac.init(new SecretKeySpec(pass, "Hmac" + macAlgo));
        int hLen = mac.getMacLength();
        int blocks = (dkLen + hLen - 1) / hLen;
        byte[] out = new byte[blocks * hLen];
        for (int i = 1; i <= blocks; i++) {
            mac.update(salt);
            mac.update(new byte[]{(byte) (i >>> 24), (byte) (i >>> 16), (byte) (i >>> 8), (byte) i});
            byte[] u = mac.doFinal();
            byte[] t = u.clone();
            for (int j = 1; j < iters; j++) {
                u = mac.doFinal(u);
                for (int k = 0; k < t.length; k++) t[k] ^= u[k];
            }
            System.arraycopy(t, 0, out, (i - 1) * hLen, hLen);
        }
        return Arrays.copyOf(out, dkLen);
    }

    /** 原始密钥模式下 HMAC 密钥：PBKDF2(rawkey, salt, 2) */
    static byte[] hmacKeyFromRaw(byte[] rawKey, byte[] salt) throws Exception {
        return pbkdf2(rawKey, salt, 2, KEY_LEN, "SHA512");
    }

    static byte[] mac(String algo, byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("Hmac" + algo);
        mac.init(new SecretKeySpec(key, "Hmac" + algo));
        return mac.doFinal(data);
    }

    /** SQLCipher 口令模式下 HMAC 密钥用 salt ^ 0x3a */
    private static byte[] xorSalt(byte[] salt) {
        byte[] s = salt.clone();
        for (int i = 0; i < s.length; i++) s[i] ^= 0x3a;
        return s;
    }

    // ---------------------------------------------------------------- 校验/解密

    static boolean verifyPage1(byte[] key, byte[] salt, byte[] page1, Params p) {
        try {
            if (page1.length < p.pageSize) return false;
            int bodyEnd = p.pageSize - p.reserve;
            byte[] payload = Arrays.copyOfRange(page1, 16, bodyEnd);
            byte[] want = Arrays.copyOfRange(page1, bodyEnd + 16, bodyEnd + 16 + p.macLen);
            byte[] got = mac(p.mac, hmacKeyFromRaw(key, salt), payload);
            return MessageDigest.isEqual(
                    Arrays.copyOf(got, p.macLen), Arrays.copyOf(want, p.macLen));
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean verifyPage1Pass(String pass, byte[] salt, byte[] page1, Params p, int iters) {
        try {
            if (page1.length < p.pageSize) return false;
            byte[] passBytes = pass.getBytes("UTF-8");
            int bodyEnd = p.pageSize - p.reserve;
            byte[] payload = Arrays.copyOfRange(page1, 16, bodyEnd);
            byte[] want = Arrays.copyOfRange(page1, bodyEnd + 16, bodyEnd + 16 + p.macLen);
            byte[] hk = pbkdf2(passBytes, xorSalt(salt), iters, KEY_LEN, "SHA1");
            byte[] got = mac(p.mac, hk, payload);
            return MessageDigest.isEqual(
                    Arrays.copyOf(got, p.macLen), Arrays.copyOf(want, p.macLen));
        } catch (Throwable t) {
            return false;
        }
    }

    public static Params probeRaw(File f, byte[] key) {
        byte[] head = readHead(f, 4096);
        if (head == null || head.length < 1024) return null;
        byte[] salt = Arrays.copyOf(head, 16);
        for (Params p : SETS) {
            if (verifyPage1(key, salt, head, p)) return p;
        }
        return null;
    }

    public static Params probePass(File f, String pass) {
        byte[] head = readHead(f, 4096);
        if (head == null || head.length < 1024) return null;
        byte[] salt = Arrays.copyOf(head, 16);
        int[] iters = {64000, 4000, 2};
        for (Params p : SETS) {
            for (int it : iters) {
                if (verifyPage1Pass(pass, salt, head, p, it)) {
                    lastIters = it;
                    return p;
                }
            }
        }
        return null;
    }

    private static int lastIters = 64000;

    public static int lastIterations() {
        return lastIters;
    }

    /**
     * 逐页解密，产出 SQLite 能直接打开的文件。
     * pass 为 null 表示用 32 字节原始密钥。
     */
    public interface Progress {
        void onProgress(int percent);
    }

    public static boolean decrypt(File src, File dst, byte[] rawKey, String pass, Params p, int iters) throws Exception {
        return decrypt(src, dst, rawKey, pass, p, iters, null);
    }

    public static boolean decrypt(File src, File dst, byte[] rawKey, String pass, Params p, int iters, Progress cb) throws Exception {
        final int ps = p.pageSize;
        final int reserve = p.reserve;
        final int payloadLen = ps - reserve;
        final long size = src.length();
        final int pages = (int) (size / ps);
        if (pages <= 0) return false;

        byte[] encKey;
        byte[] hmacKey;
        try (FileInputStream in = new FileInputStream(src)) {
            byte[] salt = new byte[16];
            if (readFully(in, salt) < 16) return false;
            if (pass != null) {
                byte[] passBytes = pass.getBytes("UTF-8");
                encKey = pbkdf2(passBytes, salt, iters, KEY_LEN, "SHA1");
                hmacKey = pbkdf2(passBytes, xorSalt(salt), iters, KEY_LEN, "SHA1");
            } else {
                encKey = Arrays.copyOf(rawKey, KEY_LEN);
                hmacKey = hmacKeyFromRaw(encKey, salt);
            }

            Cipher aes = Cipher.getInstance("AES/CBC/NoPadding");
            SecretKeySpec ks = new SecretKeySpec(encKey, "AES");

            try (FileOutputStream out = new FileOutputStream(dst)) {
                // 第 1 页：文件头 16 字节是 salt，明文页头是固定幻数
                int n1 = payloadLen - 16;
                byte[] body = new byte[n1];
                byte[] iv = new byte[16];
                if (readFully(in, body) < n1 || readFully(in, iv) < 16) return false;
                aes.init(Cipher.DECRYPT_MODE, ks, new IvParameterSpec(iv));
                byte[] dec = aes.doFinal(body);

                byte[] page0 = new byte[ps];
                byte[] magic = "SQLite format 3\u0000".getBytes("ISO-8859-1");
                System.arraycopy(magic, 0, page0, 0, 16);
                System.arraycopy(dec, 0, page0, 16, dec.length);
                if (page0[20] == 0 && reserve <= 255) page0[20] = (byte) reserve;
                out.write(page0);
                in.skip(reserve - 16);   // 跳过本页 HMAC 与填充

                byte[] page = new byte[ps];
                for (int i = 1; i < pages; i++) {
                    if (readFully(in, page) < ps) {
                        Arrays.fill(page, (byte) 0);
                    }
                    byte[] b = Arrays.copyOfRange(page, 0, payloadLen);
                    byte[] v = Arrays.copyOfRange(page, payloadLen, payloadLen + 16);
                    aes.init(Cipher.DECRYPT_MODE, ks, new IvParameterSpec(v));
                    byte[] d = aes.doFinal(b);
                    out.write(d);
                    out.write(new byte[reserve]);
                    if (cb != null && (i & 0xFF) == 0) cb.onProgress((int) (i * 100L / pages));
                }
                if (cb != null) cb.onProgress(100);
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- 工具

    public static boolean isPlainSqlite(File f) {
        byte[] head = readHead(f, 16);
        if (head == null || head.length < 16) return false;
        try {
            return new String(head, "ISO-8859-1").startsWith("SQLite format 3");
        } catch (Throwable t) {
            return false;
        }
    }

    private static byte[] readHead(File f, int n) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[n];
            int got = readFully(in, buf);
            if (got <= 0) return null;
            return got == n ? buf : Arrays.copyOf(buf, got);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int readFully(FileInputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int r = in.read(buf, off, buf.length - off);
            if (r <= 0) break;
            off += r;
        }
        return off;
    }

    /** 7 位老密钥：md5(imei + uin).substring(0, 7) */
    public static String legacyKey(String imei, String uin) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = md.digest((imei + uin).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.substring(0, 7);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 解析用户输入的密钥：64 位 hex → 32 字节；其它 → 视为口令 */
    public static byte[] parseHexKey(String text) {
        if (text == null) return null;
        String s = text.trim().replace(" ", "").replace("0x", "").replace("0X", "");
        if (s.length() != 64) return null;
        try {
            byte[] out = new byte[32];
            for (int i = 0; i < 32; i++) {
                out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }
}
