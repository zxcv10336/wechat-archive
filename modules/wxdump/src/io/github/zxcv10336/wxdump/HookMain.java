package io.github.zxcv10336.wxdump;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 挂 WCDB 的打开库方法，拿到已经带密钥的 SQLiteDatabase 实例。
 * 拿到实例后不需要任何密钥，直接用它的 rawQuery 就能读明文。
 */
public class HookMain {

    private static volatile boolean hooked;

    public static synchronized void install(ClassLoader cl) {
        if (hooked) return;
        hooked = true;

        hookClass(cl, "com.tencent.wcdb.database.SQLiteDatabase");
        hookClass(cl, "android.database.sqlite.SQLiteDatabase");
    }

    private static void hookClass(ClassLoader cl, String className) {
        Class<?> clazz;
        try {
            clazz = XposedHelpers.findClass(className, cl);
        } catch (Throwable t) {
            XposedBridge.log("[wxdump] 跳过 " + className + "（不存在）");
            return;
        }

        hookMethods(clazz, "openDatabase");
        hookMethods(clazz, "openOrCreateDatabase");
        hookMethods(clazz, "open");
        XposedBridge.log("[wxdump] 已挂钩 " + className);
    }

    private static void hookMethods(Class<?> clazz, String name) {
        try {
            XposedBridge.hookAllMethods(clazz, name, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    onOpened(param.getResult());
                }
            });
        } catch (Throwable t) {
            XposedBridge.log("[wxdump] 挂钩 " + name + " 失败: " + t);
        }
    }

    private static void onOpened(Object db) {
        if (db == null) return;
        try {
            Object pathObj = XposedHelpers.callMethod(db, "getPath");
            if (!(pathObj instanceof String)) return;
            String path = (String) pathObj;
            if (path == null) return;
            String lower = path.toLowerCase();
            boolean hit = lower.contains("enmicromsg")
                    || lower.contains("/message/")
                    || lower.contains("message_")
                    || lower.endsWith("msg.db");
            if (hit) {
                XposedBridge.log("[wxdump] 捕获消息库: " + path);
                Dumper.offer(db, path);
            }
        } catch (Throwable t) {
            XposedBridge.log("[wxdump] getPath 失败: " + t);
        }
    }
}
