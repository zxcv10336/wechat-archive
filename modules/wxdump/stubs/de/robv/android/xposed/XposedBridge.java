package de.robv.android.xposed;

import java.util.HashSet;
import java.util.Set;

public final class XposedBridge {

    public static void log(String text) {
    }

    public static void log(Throwable t) {
    }

    public static Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> clazz, String methodName, XC_MethodHook callback) {
        return new HashSet<XC_MethodHook.Unhook>();
    }

    public static Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> clazz, XC_MethodHook callback) {
        return new HashSet<XC_MethodHook.Unhook>();
    }
}
