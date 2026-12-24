package io.github.zxcv10336.wxarchive;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 导入微信备份：选文件 / 文件夹 / 压缩包 → 自动认加密参数 → 解密 → 按昵称入库。
 * 全程不需要通知权限。
 */
public class BackupImportActivity extends Activity {

    private static final int REQ_FILE = 2001;
    private static final int REQ_DIR = 2002;
    private static final long MIN_DB_SIZE = 64 * 1024;
    private static final int MAX_DEPTH = 6;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<File> picked = new ArrayList<File>();
    private final List<File> clues = new ArrayList<File>();

    private TextView tvLog;
    private EditText etKey;
    private EditText etImei;
    private ScrollView scroll;
    private volatile boolean running;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import);

        tvLog = (TextView) findViewById(R.id.tvLog);
        etKey = (EditText) findViewById(R.id.etKey);
        etImei = (EditText) findViewById(R.id.etImei);
        scroll = (ScrollView) findViewById(R.id.scroll);

        etKey.setText(Prefs.lastKey(this));

        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        findViewById(R.id.btnFile).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFile();
            }
        });

        findViewById(R.id.btnDir).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickDir();
            }
        });

        findViewById(R.id.btnAuto).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoKey();
            }
        });

        findViewById(R.id.btnGo).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                start();
            }
        });
    }

    // ------------------------------------------------------------------ 选择

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_FILE);
        } catch (Throwable t) {
            toast("没有可用的文件选择器");
        }
    }

    private void pickDir() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        try {
            startActivityForResult(i, REQ_DIR);
        } catch (Throwable t) {
            toast("系统不支持选择文件夹，请改用「选备份文件」");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        final Uri uri = data.getData();
        if (requestCode == REQ_FILE) {
            copyOne(uri);
        } else if (requestCode == REQ_DIR) {
            scanTree(uri);
        } else {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    private void copyOne(final Uri uri) {
        log("正在读取…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String name = nameOf(uri);
                    File f = copyIn(uri, name);
                    picked.clear();
                    if (name.toLowerCase().endsWith(".zip")) {
                        log("压缩包，正在展开里面的库…");
                        clues.clear();
                        List<File> inner = unzip(f, clues);
                        f.delete();
                        picked.addAll(inner);
                        for (File x : inner) log("已展开：" + x.getName() + "（" + mb(x.length()) + "）");
                        if (inner.isEmpty()) log("压缩包里没找到 .db。");
                    } else if (isBackupPackage(f)) {
                        f.delete();
                        explainBackupPackage();
                    } else {
                        picked.add(f);
                        log("已选：" + f.getName() + "（" + mb(f.length()) + "）");
                    }
                    if (!clues.isEmpty()) log("顺带找到 " + clues.size() + " 个登录信息文件，可用于推算密钥。");
                    log("点「开始解析」入库。");
                } catch (final Throwable t) {
                    log("读取失败：" + t.getMessage());
                }
            }
        }).start();
    }

    /** 微信「备份聊天记录到电脑」的包，文件头是 RMFH */
    private static boolean isBackupPackage(File f) {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            byte[] head = new byte[4];
            if (in.read(head) != 4) return false;
            return head[0] == 'R' && head[1] == 'M' && head[2] == 'F' && head[3] == 'H';
        } catch (Throwable t) {
            return false;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private void explainBackupPackage() {
        log("");
        log("—— 这一份是微信「备份聊天记录到电脑」的加密包（RMFH 容器） ——");
        log("它只有微信自己能解：加密在手机端 libaff_biz.so 里做，密钥不出手机，");
        log("电脑端只收到已经加密的文件，手里没有密钥。所以本 App 和 PC 端都解不开它。");
        log("");
        log("要读这份记录，现实可行的路：");
        log("1) 在电脑微信里把这个备份【恢复到手机】；");
        log("2) 手机微信 → 我 → 设置 → 聊天 → 聊天记录迁移与备份 → 迁移到电脑；");
        log("3) 电脑微信登录同一个号，记录会落到 xwechat_files\\wxid_xxx\\db_storage\\message；");
        log("4) 用 PC 端 v1.1.0 工具（已支持 4.x 分片库）取密钥、导出 JSON；");
        log("5) 回到本 App →「导入数据」→ 选那份 JSON，就能按昵称翻了。");
        log("");
        log("如果这个文件夹里同时还有 .db 或 zip，上面已经一起挑出来了，可以直接解析。");
    }

    private void scanTree(final Uri tree) {
        log("正在扫描文件夹…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<String[]> docs = new ArrayList<String[]>();
                    walk(tree, DocumentsContract.getTreeDocumentId(tree), 0, docs);
                    if (docs.isEmpty()) {
                        log("这个文件夹里没找到可用的备份库（.db / 压缩包）。");
                        return;
                    }
                    picked.clear();
                    clues.clear();
                    int rmfh = 0;
                    for (String[] d : docs) {
                        Uri docUri = DocumentsContract.buildDocumentUriUsingTree(tree, d[0]);
                        try {
                            File f = copyIn(docUri, d[1]);
                            if (d[1].toLowerCase().endsWith(".xml")
                                    || d[1].toLowerCase().endsWith("sysinfo.dat")) {
                                clues.add(f);
                                continue;
                            }
                            if (d[1].toLowerCase().endsWith(".zip")) {
                                List<File> inner = unzip(f, clues);
                                f.delete();
                                picked.addAll(inner);
                                log("压缩包 " + d[1] + " → 展开 " + inner.size() + " 个库");
                                continue;
                            }
                            if (isBackupPackage(f)) {
                                rmfh++;
                                f.delete();
                                continue;
                            }
                            if (f.length() < 8192) {
                                f.delete();
                                continue;
                            }
                            picked.add(f);
                            log("已选：" + d[1] + "（" + mb(f.length()) + "）");
                        } catch (Throwable t) {
                            log("读取失败：" + d[1] + "：" + t.getMessage());
                        }
                    }
                    if (!clues.isEmpty()) log("顺带找到 " + clues.size() + " 个登录信息文件，没密钥可以点「自动推算」。");
                    if (rmfh > 0) {
                        explainBackupPackage();
                    }
                    log(picked.isEmpty() ? "没有可用的库。" : "共 " + picked.size() + " 个，点「开始解析」。");
                } catch (final Throwable t) {
                    log("扫描失败：" + t.getMessage());
                }
            }
        }).start();
    }

    /** 深度 4，主要看体积和常见命名，避免漏掉没后缀的库 */
    private void walk(Uri tree, String parentId, int depth, List<String[]> out) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        Cursor c = null;
        try {
            c = getContentResolver().query(children,
                    new String[]{
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                            DocumentsContract.Document.COLUMN_SIZE},
                    null, null, null);
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long size = c.isNull(3) ? -1 : c.getLong(3);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (depth < MAX_DEPTH) walk(tree, id, depth + 1, out);
                    continue;
                }
                if (name == null) continue;
                String lower = name.toLowerCase();
                if (lower.endsWith("-wal") || lower.endsWith("-shm") || lower.endsWith("-journal")) continue;
                boolean prefs = (lower.endsWith(".xml")
                        && (id.toLowerCase().contains("shared_prefs")
                        || lower.contains("auth_info") || lower.contains("system_config")))
                        || lower.endsWith("sysinfo.dat")
                        || lower.equals("deviceinfo.dat");
                if (prefs) {
                    out.add(new String[]{id, name});
                    continue;
                }
                if (lower.endsWith(".zip")) {
                    out.add(new String[]{id, name});
                    continue;
                }
                if (isMedia(lower)) continue;
                boolean likely = lower.endsWith(".db") || lower.endsWith(".sqlite")
                        || lower.endsWith(".sqlite3") || lower.endsWith(".bin")
                        || lower.contains("enmicromsg") || lower.contains("micromsg")
                        || lower.contains("message") || lower.contains("contact")
                        || lower.indexOf('.') < 0;
                boolean bigEnough = size < 0 || size >= MIN_DB_SIZE;
                if (likely || bigEnough) out.add(new String[]{id, name});
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    private static boolean isMedia(String lower) {
        String[] skip = {".jpg", ".jpeg", ".png", ".gif", ".mp4", ".mp3", ".amr", ".silk",
                ".m4a", ".wav", ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
                ".apk", ".mov", ".avi", ".webp", ".heic", ".dat", ".txt", ".log",
                ".xml", ".json", ".html", ".htm"};
        for (String s : skip) {
            if (lower.endsWith(s)) return true;
        }
        return false;
    }

    private String nameOf(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                if (idx >= 0) {
                    String s = c.getString(idx);
                    if (s != null && !s.trim().isEmpty()) return s;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        String p = uri.getLastPathSegment();
        return p == null ? "backup.db" : p;
    }

    private File copyIn(Uri uri, String name) throws Exception {
        File dir = new File(getFilesDir(), "import");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建缓存目录");
        File out = new File(dir, safe(name));
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("打不开这个文件");
        try {
            FileOutputStream fos = new FileOutputStream(out);
            try {
                byte[] buf = new byte[1024 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                fos.flush();
            } finally {
                fos.close();
            }
        } finally {
            in.close();
        }
        return out;
    }

    private List<File> unzip(File zip, List<File> clueOut) throws Exception {
        List<File> out = new ArrayList<File>();
        File dir = new File(getFilesDir(), "import");
        if (!dir.exists()) dir.mkdirs();
        ZipInputStream zin = new ZipInputStream(new java.io.BufferedInputStream(
                new java.io.FileInputStream(zip)));
        try {
            ZipEntry e;
            int guard = 0;
            byte[] buf = new byte[1024 * 1024];
            while ((e = zin.getNextEntry()) != null && guard < 500) {
                guard++;
                if (e.isDirectory()) continue;
                String n = e.getName() == null ? "" : e.getName();
                String lower = n.toLowerCase();
                boolean isXml = (lower.endsWith(".xml")
                        && (lower.contains("shared_prefs") || lower.contains("auth_info")
                        || lower.contains("system_config")))
                        || lower.endsWith("sysinfo.dat");
                if (!isXml
                        && !(lower.endsWith(".db") || lower.endsWith(".sqlite") || lower.contains("enmicromsg"))) {
                    continue;
                }
                File f = new File(dir, safe(new File(n).getName()));
                FileOutputStream fos = new FileOutputStream(f);
                try {
                    int r;
                    while ((r = zin.read(buf)) > 0) fos.write(buf, 0, r);
                } finally {
                    fos.close();
                }
                if (isXml) {
                    clueOut.add(f);
                } else if (f.length() > 8192) {
                    out.add(f);
                } else {
                    f.delete();
                }
            }
        } finally {
            zin.close();
        }
        return out;
    }

    private static String safe(String name) {
        return name.replaceAll("[^\\w\\.\\-]", "_");
    }

    // ------------------------------------------------------------------ 自动推算密钥

    private void autoKey() {
        if (running) return;
        if (clues.isEmpty()) {
            toast("没找到登录信息文件，选上一层文件夹再试");
            log("");
            log("没有 shared_prefs，也没有 sysinfo.dat，推不出 uin。");
            log("· 往上选一层：选 `com.tencent.mm` 或 `MicroMsg` 的**上一级文件夹**，别只选某个人目录；");
            log("· 或者直接用「原手机 IMEI」+ 手填密钥；");
            log("· 实在没有，就用 PC 端工具从电脑微信取密钥。");
            return;
        }
        final String manual = etImei.getText() == null ? "" : etImei.getText().toString().trim();
        log("");
        log("=== 自动推算密钥 ===");

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    KeyFinder.Info info = KeyFinder.scan(clues);
                    log("登录信息文件：" + info.files);
                    log("uin：" + (info.uins.isEmpty() ? "没找到" : info.uins.toString()));
                    log("设备号：" + (info.devices.isEmpty() ? "没找到" : info.devices.toString()));

                    List<String> cands = info.usable()
                            ? KeyFinder.candidates(info, manual)
                            : KeyFinder.blindCandidates(clues, manual);
                    if (!info.usable()) {
                        log("没找到明确的 uin，改用「盲试」：把文件里出现的数字都当 uin 试一遍。");
                    }
                    if (cands.isEmpty()) {
                        log("有 uin 但缺 IMEI：在上面「原手机 IMEI」里填上（拨号 *#06#），再点一次。");
                        return;
                    }

                    List<File> encs = new ArrayList<File>();
                    for (File f : picked) if (!SqlCipher.isPlainSqlite(f)) encs.add(f);
                    java.util.Collections.sort(encs, new java.util.Comparator<File>() {
                        @Override
                        public int compare(File a, File b) {
                            return Long.compare(b.length(), a.length());
                        }
                    });
                    if (encs.isEmpty()) {
                        log("现在还没有选加密库，先选文件或文件夹。");
                        return;
                    }

                    int tried = 0;
                    log("候选密钥 " + cands.size() + " 个，开始校验（最坏要一会儿）");
                    for (String k : cands) {
                        for (File f : encs) {
                            SqlCipher.Params p = SqlCipher.probePass(f, k);
                            if (p != null) {
                                log("命中：" + k + "（" + p.label + "，迭代 " + SqlCipher.lastIterations() + "）");
                                Prefs.setLastKey(BackupImportActivity.this, k);
                                final String kk = k;
                                ui.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        etKey.setText(kk);
                                        toast("已推出密钥，点「开始解析」");
                                    }
                                });
                                return;
                            }
                        }
                        tried++;
                        if (tried % 25 == 0) log("已试 " + tried + " 个候选…");
                    }
                    log("都对不上。两种可能：");
                    log("1) IMEI 不对（换手机、刷机都会变），试试原始那台机器的；");
                    log("2) 这版微信不是 7 位口令，8.x 用的是 32 字节原始密钥，只能从内存取（PC 端工具或 root 机）。");
                } catch (final Throwable t) {
                    log("推算出错：" + t.getMessage());
                }
            }
        }).start();
    }

    // ------------------------------------------------------------------ 解析

    private void start() {
        if (running) return;
        if (picked.isEmpty()) {
            toast("先选备份文件、压缩包或文件夹");
            return;
        }
        final String keyText = etKey.getText() == null ? "" : etKey.getText().toString().trim();
        running = true;
        log("");
        log("=== 开始解析 " + picked.size() + " 个文件 ===");

        new Thread(new Runnable() {
            @Override
            public void run() {
                List<File> ready = new ArrayList<File>();
                int total = 0;
                int chats = 0;
                try {
                    // 一、把每个文件弄成能读的明文库
                    for (File f : picked) {
                        log("— " + f.getName() + "（" + mb(f.length()) + "）");
                        try {
                            long free = new StatFs(getFilesDir().getAbsolutePath()).getAvailableBytes();
                            if (free < f.length() * 2) {
                                log("提示：剩余空间 " + mb(free) + "，可能不够解密这个库。");
                            }
                        } catch (Throwable ignored) {
                        }

                        if (SqlCipher.isPlainSqlite(f)) {
                            log("明文 SQLite。");
                            ready.add(f);
                            continue;
                        }
                        if (keyText.isEmpty()) {
                            log("这是加密库，需要密钥：填 64 位十六进制（或旧版 7 位口令）后重试。");
                            continue;
                        }
                        byte[] raw = SqlCipher.parseHexKey(keyText);
                        SqlCipher.Params p = raw != null
                                ? SqlCipher.probeRaw(f, raw)
                                : SqlCipher.probePass(f, keyText);
                        if (p == null) {
                            log("密钥对不上，或参数不在支持范围（页大小/预留/HMAC）。");
                            continue;
                        }
                        log("匹配参数：" + p.label + (raw == null ? "，口令模式" : "，原始密钥"));

                        File plain = new File(f.getParentFile(), f.getName() + ".plain.db");
                        if (plain.exists() && !plain.delete()) log("旧缓存删不掉，可能覆盖失败。");
                        long t0 = System.currentTimeMillis();
                        boolean ok = SqlCipher.decrypt(f, plain, raw,
                                raw == null ? keyText : null, p, SqlCipher.lastIterations(),
                                new SqlCipher.Progress() {
                                    private int last = -1;

                                    @Override
                                    public void onProgress(int percent) {
                                        if (percent / 20 != last) {
                                            last = percent / 20;
                                            log("解密 " + percent + "%");
                                        }
                                    }
                                });
                        if (!ok || !plain.exists() || plain.length() == 0) {
                            log("解密产出为空，跳过。");
                            continue;
                        }
                        log("解密完成，用时 " + ((System.currentTimeMillis() - t0) / 1000) + " 秒");
                        Prefs.setLastKey(BackupImportActivity.this, keyText);
                        ready.add(plain);
                    }

                    if (ready.isEmpty()) {
                        log("");
                        log("=== 没有能读的库，结束 ===");
                        return;
                    }

                    // 二、先把所有库里的通讯录合起来（通讯录和消息分开存时，靠这一步才能翻译昵称）
                    Map<String, String> names = new HashMap<String, String>();
                    for (File f : ready) names.putAll(BackupReader.contacts(f));
                    log("");
                    log("通讯录合计 " + names.size() + " 个名字");

                    // 三、逐个导消息
                    for (File f : ready) {
                        if (!BackupReader.hasMessages(f)) {
                            log("跳过（没有消息表）：" + f.getName());
                            continue;
                        }
                        BackupReader.Result r = BackupReader.importDb(BackupImportActivity.this, f, names,
                                new BackupReader.Log() {
                                    @Override
                                    public void log(String s) {
                                        BackupImportActivity.this.log("  " + s);
                                    }
                                });
                        total += r.messages;
                        chats += r.chats;
                        log("→ 会话 " + r.chats + " 个，新增消息 " + r.messages + " 条");
                    }

                    log("");
                    log("=== 完成：新增 " + total + " 条消息 / " + chats + " 个会话 ===");
                    if (total == 0) {
                        log("一条都没进来：多半是密钥不对，或者这些消息之前已经导入过（自动去重）。");
                    }
                } catch (final Throwable t) {
                    log("出错：" + t.getClass().getSimpleName() + " " + t.getMessage());
                } finally {
                    for (File f : ready) if (f.getName().endsWith(".plain.db")) f.delete();
                    for (File f : picked) f.delete();
                    for (File f : clues) f.delete();
                    picked.clear();
                    clues.clear();
                    running = false;
                }
            }
        }).start();
    }

    // ------------------------------------------------------------------ 杂项

    private void log(final String s) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                tvLog.append(s + "\n");
                scroll.post(new Runnable() {
                    @Override
                    public void run() {
                        scroll.fullScroll(View.FOCUS_DOWN);
                    }
                });
            }
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private static String mb(long bytes) {
        if (bytes >= 1024L * 1024L) return String.format("%.1f MB", bytes / 1048576.0);
        return String.format("%.0f KB", bytes / 1024.0);
    }
}
