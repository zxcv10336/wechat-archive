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
import java.util.List;

/**
 * 导入微信备份：选文件或文件夹 → 自动认加密参数 → 解密 → 按昵称入库。
 */
public class BackupImportActivity extends Activity {

    private static final int REQ_FILE = 2001;
    private static final int REQ_DIR = 2002;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<File> picked = new ArrayList<>();

    private TextView tvLog;
    private EditText etKey;
    private ScrollView scroll;
    private boolean running;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import);

        tvLog = (TextView) findViewById(R.id.tvLog);
        etKey = (EditText) findViewById(R.id.etKey);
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
        log("正在读取文件…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File f = copyIn(uri, nameOf(uri));
                    picked.clear();
                    picked.add(f);
                    log("已选：" + f.getName() + "（" + mb(f.length()) + "）");
                    log("点「开始解析」入库。");
                } catch (final Throwable t) {
                    log("读取失败：" + t.getMessage());
                }
            }
        }).start();
    }

    private void scanTree(final Uri tree) {
        log("正在扫描文件夹里的 .db…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    List<String[]> docs = new ArrayList<>();
                    walk(tree, DocumentsContract.getTreeDocumentId(tree), 0, docs);
                    if (docs.isEmpty()) {
                        log("这个文件夹里没找到 .db 备份。");
                        return;
                    }
                    picked.clear();
                    for (String[] d : docs) {
                        Uri docUri = DocumentsContract.buildDocumentUriUsingTree(tree, d[0]);
                        try {
                            File f = copyIn(docUri, d[1]);
                            if (f.length() < 8192) {
                                log("跳过（太小）：" + d[1]);
                                continue;
                            }
                            picked.add(f);
                            log("已选：" + d[1] + "（" + mb(f.length()) + "）");
                        } catch (Throwable t) {
                            log("读取失败：" + d[1] + "：" + t.getMessage());
                        }
                    }
                    log(picked.isEmpty() ? "没有可用的库。" : "共 " + picked.size() + " 个，点「开始解析」。");
                } catch (final Throwable t) {
                    log("扫描失败：" + t.getMessage());
                }
            }
        }).start();
    }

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
                    if (depth < 3) walk(tree, id, depth + 1, out);
                    continue;
                }
                if (name == null) continue;
                String lower = name.toLowerCase();
                boolean looksDb = lower.endsWith(".db") || lower.endsWith(".sqlite")
                        || lower.startsWith("enmicromsg") || lower.contains("microMsg".toLowerCase());
                if (!looksDb) continue;
                if (lower.endsWith("-wal") || lower.endsWith("-shm") || lower.endsWith("-journal")) continue;
                if (size > 0 && size < 8192) continue;
                out.add(new String[]{id, name});
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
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

    private static String safe(String name) {
        return name.replaceAll("[^\\w\\.\\-]", "_");
    }

    // ------------------------------------------------------------------ 解析

    private void start() {
        if (running) return;
        if (picked.isEmpty()) {
            toast("先选备份文件或文件夹");
            return;
        }
        final String keyText = etKey.getText() == null ? "" : etKey.getText().toString().trim();
        running = true;
        log("");
        log("=== 开始解析 ===");

        new Thread(new Runnable() {
            @Override
            public void run() {
                int total = 0;
                int chats = 0;
                try {
                    for (File f : picked) {
                        log("— " + f.getName() + "（" + mb(f.length()) + "）");
                        File db = f;

                        try {
                            long free = new StatFs(getFilesDir().getAbsolutePath()).getAvailableBytes();
                            if (free < f.length() * 2) {
                                log("提示：剩余空间 " + mb(free) + "，可能不足以解密这个库。");
                            }
                        } catch (Throwable ignored) {
                        }

                        if (SqlCipher.isPlainSqlite(f)) {
                            log("明文 SQLite，直接解析。");
                        } else {
                            if (keyText.isEmpty()) {
                                log("这是加密库，需要密钥：填 64 位十六进制密钥（或旧版 7 位口令）后重试。");
                                continue;
                            }
                            byte[] raw = SqlCipher.parseHexKey(keyText);
                            SqlCipher.Params p = raw != null
                                    ? SqlCipher.probeRaw(f, raw)
                                    : SqlCipher.probePass(f, keyText);
                            if (p == null) {
                                log("密钥对不上，或这个库的参数不在支持范围（页大小/预留/HMAC 组合）。");
                                continue;
                            }
                            log("匹配参数：" + p.label
                                    + (raw == null ? "，口令模式" : "，原始密钥"));

                            File plain = new File(f.getParentFile(), f.getName() + ".plain.db");
                            if (plain.exists() && !plain.delete()) log("旧的缓存文件删不掉，可能覆盖失败。");
                            long t0 = System.currentTimeMillis();
                            boolean ok = SqlCipher.decrypt(f, plain, raw,
                                    raw == null ? keyText : null, p, SqlCipher.lastIterations(),
                                    new SqlCipher.Progress() {
                                        private int last = -1;

                                        @Override
                                        public void onProgress(int percent) {
                                            if (percent / 10 != last) {
                                                last = percent / 10;
                                                log("解密 " + percent + "%");
                                            }
                                        }
                                    });
                            if (!ok || !plain.exists() || plain.length() == 0) {
                                log("解密产出为空，放弃这个库。");
                                continue;
                            }
                            log("解密完成，用时 " + ((System.currentTimeMillis() - t0) / 1000) + " 秒");
                            Prefs.setLastKey(BackupImportActivity.this, keyText);
                            db = plain;
                        }

                        BackupReader.Result r = BackupReader.importDb(BackupImportActivity.this, db,
                                new BackupReader.Log() {
                                    @Override
                                    public void log(String s) {
                                        BackupImportActivity.this.log("  " + s);
                                    }
                                });
                        total += r.messages;
                        chats += r.chats;
                        log("→ 会话 " + r.chats + " 个，新增消息 " + r.messages + " 条");

                        if (db != f) db.delete();
                        f.delete();
                    }
                    log("");
                    log("=== 完成：新增 " + total + " 条消息 / " + chats + " 个会话 ===");
                    if (total == 0) {
                        log("一条都没进来：多半是密钥不对，或者这些消息之前已经导入过（自动去重）。");
                    }
                } catch (final Throwable t) {
                    log("出错：" + t.getClass().getSimpleName() + " " + t.getMessage());
                } finally {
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
