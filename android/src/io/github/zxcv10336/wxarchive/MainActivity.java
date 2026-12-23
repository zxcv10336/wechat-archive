package io.github.zxcv10336.wxarchive;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_IMPORT = 1002;

    private ListView list;
    private TextView tvChatCount, tvMsgCount, tvTodayCount, tvStatus, tvStatusHint, tvEmpty;
    private View dot;
    private boolean prompted;
    private ChatAdapter adapter;
    private final List<Model.Chat> data = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        list = (ListView) findViewById(R.id.list);
        tvChatCount = (TextView) findViewById(R.id.tvChatCount);
        tvMsgCount = (TextView) findViewById(R.id.tvMsgCount);
        tvTodayCount = (TextView) findViewById(R.id.tvTodayCount);
        tvStatus = (TextView) findViewById(R.id.tvStatus);
        tvStatusHint = (TextView) findViewById(R.id.tvStatusHint);
        tvEmpty = (TextView) findViewById(R.id.tvEmpty);
        dot = findViewById(R.id.dot);

        adapter = new ChatAdapter();
        list.setAdapter(adapter);

        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Model.Chat c = data.get(position);
                Intent i = new Intent(MainActivity.this, ChatActivity.class);
                i.putExtra("chat", c.name);
                startActivity(i);
            }
        });

        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                Model.Chat c = data.get(position);
                ExportFlow.choose(MainActivity.this, c.name);
                return true;
            }
        });

        findViewById(R.id.btnSettings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });

        findViewById(R.id.btnAuth).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                NotificationAccess.openSettings(MainActivity.this);
            }
        });

        findViewById(R.id.btnExport).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (data.isEmpty()) {
                    Toast.makeText(MainActivity.this, "还没有数据可导出", Toast.LENGTH_SHORT).show();
                    return;
                }
                ExportFlow.choose(MainActivity.this, null);
            }
        });

        findViewById(R.id.btnImport).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseImport();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        if (!NotificationAccess.isGranted(this) && !prompted) {
            prompted = true;
            new AlertDialog.Builder(this)
                    .setTitle("需要通知读取权限")
                    .setMessage("这个 App 不 root、不读屏、不截图。它只读取微信的通知，把每一条新消息写到本地数据库里。\n\n请在弹出的设置页里找到「微信归档」并允许。授权后返回即可开始。")
                    .setPositiveButton("去授权", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            NotificationAccess.openSettings(MainActivity.this);
                        }
                    })
                    .setNegativeButton("稍后", null)
                    .show();
        }
    }

    private void refresh() {
        boolean ok = NotificationAccess.isGranted(this);
        tvStatus.setText(ok ? "正在归档" : "未授权通知读取");
        tvStatusHint.setText(ok
                ? "微信新消息会自动落库。保持本 App 在后台不被清理，即可持续记录。"
                : "授权通知读取后开始归档。历史消息无法追溯，可用 PC 端工具导出后导入。");

        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(ok ? 0xFF2ED573 : 0xFFFFB020);
        dot.setBackground(gd);

        findViewById(R.id.btnAuth).setVisibility(ok ? View.GONE : View.VISIBLE);

        int[] st = ArchiveDb.get(this).stats();
        tvChatCount.setText(String.valueOf(st[0]));
        tvMsgCount.setText(String.valueOf(st[1]));
        tvTodayCount.setText(String.valueOf(st[2]));

        data.clear();
        data.addAll(ArchiveDb.get(this).chats());
        adapter.notifyDataSetChanged();

        tvEmpty.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(data.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void chooseImport() {
        new AlertDialog.Builder(this)
                .setTitle("导入")
                .setItems(new String[]{
                        "从微信备份数据库导入（自动解密 · 按昵称）",
                        "从 JSON / CSV 导出文件导入"}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            startActivity(new Intent(MainActivity.this, BackupImportActivity.class));
                        } else {
                            pickJson();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickJson() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_IMPORT);
        } catch (Throwable t) {
            Toast.makeText(this, "没有可用的文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (ExportFlow.handleResult(this, requestCode, resultCode, data)) return;

        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                int n = ImportHelper.importFrom(this, in);
                Toast.makeText(this, "导入完成，新增 " + n + " 条", Toast.LENGTH_LONG).show();
                refresh();
            } catch (Throwable t) {
                Toast.makeText(this, "导入失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private class ChatAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return data.size();
        }

        @Override
        public Object getItem(int i) {
            return data.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = getLayoutInflater().inflate(R.layout.item_chat, parent, false);
            Model.Chat c = data.get(i);

            TextView avatar = (TextView) v.findViewById(R.id.avatar);
            TextView name = (TextView) v.findViewById(R.id.name);
            TextView preview = (TextView) v.findViewById(R.id.preview);
            TextView time = (TextView) v.findViewById(R.id.time);
            TextView count = (TextView) v.findViewById(R.id.count);

            String n = c.name == null ? "?" : c.name;
            avatar.setText(n.length() > 0 ? n.substring(0, 1) : "?");
            name.setText(c.group ? n + "  ·群" : n);
            preview.setText(c.preview == null ? "" : c.preview);
            time.setText(Model.listTime(c.lastTs));
            count.setText(c.cnt + " 条");
            return v;
        }
    }
}
