package com.custom.unlocklogo;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {
    private static final String TAG = "[unlocklogo] ";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        ClassLoader cl = lpparam.classLoader;

        // 策略 1：拦截 NotificationStackScrollLayout 锁屏最大展示通知卡片数，设为 0 迫使全部折叠进 NotificationShelf 图标栏
        try {
            Class<?> nsslClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout", cl
            );
            XposedBridge.hookAllMethods(nsslClass, "getMaxDisplayedNotifications", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Boolean) {
                        boolean onLockscreen = (Boolean) param.args[0];
                        if (onLockscreen) {
                            param.setResult(0);
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked NotificationStackScrollLayout.getMaxDisplayedNotifications");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Strategy 1 skipped: " + t.getMessage());
        }

        // 策略 2：强制激活锁屏通知收纳架 (NotificationShelf) 的图标汇总渲染状态
        try {
            Class<?> shelfClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.NotificationShelf", cl
            );
            XposedBridge.hookAllMethods(shelfClass, "updateAppearance", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        XposedHelpers.setBooleanField(param.thisObject, "mShowNotificationShelf", true);
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked NotificationShelf.updateAppearance");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Strategy 2 skipped: " + t.getMessage());
        }

        // 策略 3：拦截 MIUI 定制的锁屏通知展开控制器，阻止在锁屏界面自动展开大卡片
        try {
            Class<?> lockscreenController = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayoutController", cl
            );
            XposedBridge.hookAllMethods(lockscreenController, "setMaxDisplayedNotifications", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer) {
                        try {
                            int state = XposedHelpers.getIntField(param.thisObject, "mBarState");
                            if (state == 1) {
                                param.args[0] = 0;
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable ignored) {}
    }
}
