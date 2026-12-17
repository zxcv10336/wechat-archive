package io.github.zxcv10336.wxdump;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int pad = (int) (getResources().getDisplayMetrics().density * 20);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(0xFF0B0D11);

        TextView tv = new TextView(this);
        tv.setTextColor(0xFFE9EDF5);
        tv.setTextSize(14);
        tv.setLineSpacing(0, 1.5f);
        tv.setText("微信归档 · Root 模块\n\n"
                + "前提：设备已 root，已安装 LSPosed，并在 LSPosed 里启用本模块、勾选微信、重启微信。\n\n"
                + "工作方式：模块注入微信进程，挂 WCDB 的打开库方法，拿到已经带密钥的连接后直接读表。"
                + "因此不需要密钥，也不需要解密，能拿到全部历史消息。\n\n"
                + "导出位置：Download/wxdump/ 下的 JSON，回到「微信归档」App 用「导入数据」选中即可。\n\n"
                + "打开微信并进入聊天列表后，约 15 秒会自动导出一次；也可以点下面的按钮手动触发。");

        root.addView(tv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Button btn = new Button(this);
        btn.setText("立即导出");
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Dumper.ACTION);
                i.setPackage("com.tencent.mm");
                sendBroadcast(i);
                Toast.makeText(MainActivity.this, "已通知微信进程导出，稍后去 Download/wxdump 看看", Toast.LENGTH_LONG).show();
            }
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = pad;
        root.addView(btn, lp);

        setContentView(root);
    }
}
