package io.github.zxcv10336.wxarchive;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class ChatActivity extends Activity {

    private final List<Model.Msg> data = new ArrayList<>();
    private MsgAdapter adapter;
    private String chat;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);

        chat = getIntent().getStringExtra("chat");
        TextView title = (TextView) findViewById(R.id.tvTitle);
        title.setText(chat == null ? "会话" : chat);

        ListView list = (ListView) findViewById(R.id.list);
        adapter = new MsgAdapter();
        list.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        findViewById(R.id.btnExportChat).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ExportFlow.choose(ChatActivity.this, chat);
            }
        });

        load();
    }

    private void load() {
        data.clear();
        if (chat != null) data.addAll(ArchiveDb.get(this).messages(chat));
        adapter.notifyDataSetChanged();
        findViewById(R.id.tvEmpty).setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
        findViewById(R.id.list).setVisibility(data.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        if (ExportFlow.handleResult(this, requestCode, resultCode, data)) return;
        super.onActivityResult(requestCode, resultCode, data);
    }

    private class MsgAdapter extends BaseAdapter {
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
            if (v == null) v = getLayoutInflater().inflate(R.layout.item_msg, parent, false);
            Model.Msg m = data.get(i);

            TextView sender = (TextView) v.findViewById(R.id.sender);
            TextView content = (TextView) v.findViewById(R.id.content);
            TextView time = (TextView) v.findViewById(R.id.time);

            boolean showSender = m.sender != null && !m.sender.equals(m.chat);
            sender.setVisibility(showSender ? View.VISIBLE : View.GONE);
            if (showSender) sender.setText(m.sender);

            content.setText(m.content);
            time.setText(Model.fullTime(m.ts));
            return v;
        }
    }
}
