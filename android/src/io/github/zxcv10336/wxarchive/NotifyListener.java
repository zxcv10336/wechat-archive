package io.github.zxcv10336.wxarchive;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只读取通知，不碰微信进程、不读屏、不截图。
 * 微信每来一条新消息，通知里带的标题/正文就被落到本地库。
 */
public class NotifyListener extends NotificationListenerService {

    private static final String WECHAT = "com.tencent.mm";
    private static final Pattern GROUP_PREFIX = Pattern.compile("^([^\\s:：]{1,24})[：:]\\s*([\\s\\S]+)$");

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (!WECHAT.equals(sbn.getPackageName())) return;
        if (!Prefs.isEnabled(this)) return;
        try {
            handle(sbn);
        } catch (Throwable ignored) {
        }
    }

    private static String str(CharSequence cs) {
        return cs == null ? null : cs.toString();
    }

    private void handle(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null) return;
        Bundle e = n.extras;
        if (e == null) return;

        String conv = str(e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        String title = str(e.getCharSequence(Notification.EXTRA_TITLE));
        String text = str(e.getCharSequence(Notification.EXTRA_TEXT));

        List<Item> items = new ArrayList<>();

        Parcelable[] arr = null;
        try {
            arr = e.getParcelableArray(Notification.EXTRA_MESSAGES);
        } catch (Throwable ignored) {
        }
        if (arr != null) {
            for (Parcelable p : arr) {
                if (!(p instanceof Bundle)) continue;
                Bundle b = (Bundle) p;
                String c = str(b.getCharSequence("text"));
                if (c == null || c.trim().isEmpty()) continue;
                String s = str(b.getCharSequence("sender"));
                long t = b.getLong("time", sbn.getPostTime());
                items.add(new Item(s, c.trim(), t));
            }
        }
        if (items.isEmpty() && text != null && !text.trim().isEmpty()) {
            items.add(new Item(title, text.trim(), sbn.getPostTime()));
        }
        if (items.isEmpty()) return;

        ArchiveDb db = ArchiveDb.get(this);

        for (Item it : items) {
            String chat;
            boolean group = false;
            String sender = it.sender;

            if (conv != null && !conv.trim().isEmpty()) {
                chat = conv.trim();
                if (sender != null && !sender.trim().isEmpty()) {
                    sender = sender.trim();
                    group = !sender.equals(chat);
                } else {
                    sender = chat;
                }
            } else if (title != null && !title.trim().isEmpty()) {
                chat = title.trim();
                sender = null;
                Matcher m = GROUP_PREFIX.matcher(it.content);
                if (m.matches()) {
                    sender = m.group(1).trim();
                    it.content = m.group(2).trim();
                    group = true;
                }
            } else {
                continue;
            }

            if (isNoise(chat, it.content)) continue;
            db.insert(chat, group, sender, it.content, it.ts);
        }
    }

    /** 过滤掉微信的汇总类通知（"你收到一条新消息"之类） */
    private boolean isNoise(String chat, String content) {
        if (chat == null) return true;
        if ("微信".equals(chat) || "WeChat".equals(chat)) return true;
        if (content == null) return true;
        String c = content;
        if (c.contains("条新消息") && c.length() < 20) return true;
        if (c.startsWith("你收到了一条")) return true;
        return false;
    }

    private static class Item {
        final String sender;
        String content;
        final long ts;

        Item(String sender, String content, long ts) {
            this.sender = sender;
            this.content = content;
            this.ts = ts;
        }
    }
}
