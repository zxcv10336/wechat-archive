package io.github.zxcv10336.wxarchive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.Switch;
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

        findViewById(R.id.btnPerm).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                NotificationAccess.openSettings(SettingsActivity.this);
            }
        });

        Switch sw = (Switch) findViewById(R.id.swEnabled);
        sw.setChecked(Prefs.isEnabled(this));
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                Prefs.setEnabled(SettingsActivity.this, checked);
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
                + "原理：读取系统通知，把微信每条新消息写入本机 SQLite。不 root、不做无障碍读屏、不截图、不联网、不上传。\n\n"
                + "数据上限：只从授权那一刻开始记录；图片/语音只保留占位文字。要拿完整历史，请用 PC 端工具解密导出后，在这里用「导入数据」并库。");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean ok = NotificationAccess.isGranted(this);
        TextView tv = (TextView) findViewById(R.id.tvPerm);
        tv.setText(ok ? "已授权 · 正在监听微信通知" : "未授权 · 收不到任何消息");
        tv.setTextColor(ok ? 0xFF2ED573 : 0xFFFFB020);

        int[] st = ArchiveDb.get(this).stats();
        TextView info = (TextView) findViewById(R.id.tvDataInfo);
        info.setText("会话 " + st[0] + " 个 · 消息 " + st[1] + " 条 · 今日 " + st[2] + " 条\n"
                + "存储位置：应用私有目录 archive.db");
    }
}
