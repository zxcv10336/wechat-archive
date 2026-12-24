package io.github.zxcv10336.wxarchive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        final EditText et = (EditText) findViewById(R.id.etBlock);
        et.setText(Prefs.blockKeywords(this));

        findViewById(R.id.btnSaveBlock).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setBlockKeywords(SettingsActivity.this, et.getText().toString());
                Toast.makeText(SettingsActivity.this, "已保存", Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.btnClear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(SettingsActivity.this)
                        .setTitle("确认清空")
                        .setMessage("将删除本机归档的全部会话和消息，且不可恢复。建议先导出。")
                        .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                ArchiveDb.get(SettingsActivity.this).clearAll();
                                Toast.makeText(SettingsActivity.this, "已清空", Toast.LENGTH_SHORT).show();
                                refresh();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });

        String version = "1.0";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        TextView about = (TextView) findViewById(R.id.tvAbout);
        about.setText("微信归档 v" + version + "\n\n"
                + "主用法：导入微信备份的 .db（或整个文件夹 / 压缩包）。App 自己认加密参数、自己解密，再用库里的通讯录把 wxid 换成昵称。不 root、不读屏、不截图、不联网、不上传。\n\n"
                + "通知归档是可选项，默认关闭。开了才会在微信来新消息时顺手记一条；不开完全不影响导入、查看和导出。");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {

        int[] st = ArchiveDb.get(this).stats();
        TextView info = (TextView) findViewById(R.id.tvDataInfo);
        info.setText("会话 " + st[0] + " 个 · 消息 " + st[1] + " 条 · 今日 " + st[2] + " 条\n"
                + "存储位置：应用私有目录 archive.db");
    }
}
