package io.github.zxcv10336.wxarchive;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 导入 PC 端工具导出的 JSON（或本 App 自己导出的 JSON）。
 * 兼容 {"messages":[...]} 与裸数组两种写法。
 */
public class ImportHelper {

    public static int importFrom(Context ctx, InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();

        String text = new String(bos.toByteArray(), "UTF-8").trim();
        if (text.startsWith("\uFEFF")) text = text.substring(1);

        JSONArray arr;
        if (text.startsWith("{")) {
            JSONObject o = new JSONObject(text);
            arr = o.optJSONArray("messages");
            if (arr == null) arr = o.optJSONArray("data");
            if (arr == null) arr = o.optJSONArray("list");
        } else {
            arr = new JSONArray(text);
        }
        if (arr == null) throw new Exception("JSON 结构不认识：缺少 messages 数组");

        List<Model.Msg> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String chat = first(o, "chat", "talker", "conversation", "roomName");
            if (chat == null || chat.trim().isEmpty()) chat = first(o, "nickname", "remark", "name");
            if (chat == null || chat.trim().isEmpty()) continue;

            Model.Msg m = new Model.Msg();
            m.chat = chat;
            m.sender = first(o, "sender", "from", "senderName", "displayName");
            m.content = first(o, "content", "text", "msg", "strContent");
            if (m.content == null) m.content = "";
            m.ts = o.optLong("ts", 0);
            if (m.ts == 0) m.ts = o.optLong("createTime", 0);
            if (m.ts == 0) m.ts = o.optLong("time", 0);
            if (m.ts < 100000000000L && m.ts > 0) m.ts = m.ts * 1000L;
            list.add(m);
        }
        return ArchiveDb.get(ctx).bulkInsert(list);
    }

    private static String first(JSONObject o, String... keys) {
        for (String k : keys) {
            if (o.has(k) && !o.isNull(k)) {
                String v = o.optString(k, null);
                if (v != null && !v.isEmpty()) return v;
            }
        }
        return null;
    }
}
