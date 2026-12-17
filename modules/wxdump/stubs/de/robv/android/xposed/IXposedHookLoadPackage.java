package de.robv.android.xposed;

/**
 * 编译期桩：真实实现由 LSPosed 在运行时提供。
 * 方法签名必须与官方 API 完全一致。
 */
public interface IXposedHookLoadPackage {
    void handleLoadPackage(de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam lpparam) throws Throwable;
}
