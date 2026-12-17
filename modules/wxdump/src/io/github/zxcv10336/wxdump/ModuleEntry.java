package io.github.zxcv10336.wxdump;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed 入口：只在微信进程里生效。
 */
public class ModuleEntry implements IXposedHookLoadPackage {

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (lp == null || !"com.tencent.mm".equals(lp.packageName)) return;
        if (lp.classLoader == null) return;

        XposedBridge.log("[wxdump] 注入 " + lp.processName);
        try {
            HookMain.install(lp.classLoader);
        } catch (Throwable t) {
            XposedBridge.log("[wxdump] 安装钩子失败");
            XposedBridge.log(t);
        }
    }
}
