package io.github.zxcv10336.wxarchive;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;

public class ExportFlow {

    public static final int REQ_SAVE = 1001;

    private static File pending;

    public static void choose(final Activity a, final String chat) {
        new AlertDialog.Builder(a)
                .setTitle(chat == null ? "导出全部记录" : "导出：" + chat)
                .setItems(ExportHelper.LABELS, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        run(a, chat, which);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void run(final Activity a, final String chat, final int fmt) {
        final ProgressDialog pd = new ProgressDialog(a);
        pd.setMessage("正在生成…");
        pd.setCancelable(false);
        pd.show();

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final File f = ExportHelper.build(a, chat, fmt);
                    a.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            pd.dismiss();
                            pending = f;
                            saveAs(a, f, fmt);
                        }
                    });
                } catch (final Exception e) {
                    a.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            pd.dismiss();
                            Toast.makeText(a, "生成失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private static void saveAs(Activity a, File f, int fmt) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(ExportHelper.mime(fmt));
        i.putExtra(Intent.EXTRA_TITLE, f.getName());
        try {
            a.startActivityForResult(i, REQ_SAVE);
        } catch (Throwable t) {
            Toast.makeText(a, "已生成：" + f.getAbsolutePath(), Toast.LENGTH_LONG).show();
        }
    }

    public static boolean handleResult(Activity a, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_SAVE) return false;
        if (pending == null) return true;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            Toast.makeText(a, "已取消保存，文件在：" + pending.getAbsolutePath(), Toast.LENGTH_LONG).show();
            pending = null;
            return true;
        }
        Uri uri = data.getData();
        try {
            FileInputStream in = new FileInputStream(pending);
            OutputStream out = a.getContentResolver().openOutputStream(uri);
            if (out == null) throw new Exception("无法写入目标文件");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.flush();
            out.close();
            Toast.makeText(a, "已保存到所选位置", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(a, "保存失败：" + t.getMessage() + "\n文件仍在：" + pending.getAbsolutePath(), Toast.LENGTH_LONG).show();
        }
        pending = null;
        return true;
    }
}
