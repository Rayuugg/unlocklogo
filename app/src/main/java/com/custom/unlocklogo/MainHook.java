package com.custom.unlocklogo;

import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {
    private static final String TAG = "[unlocklogo] ";
    private static volatile boolean isKeyguard = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        ClassLoader cl = lpparam.classLoader;

        // 1. 监听锁屏状态 (1 = 锁屏 KEYGUARD, 0 = 桌面/下拉栏 SHADE, 2 = 锁屏下拉栏)
        try {
            Class<?> stateControllerClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.StatusBarStateControllerImpl", cl
            );
            XposedBridge.hookAllMethods(stateControllerClass, "setState", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args != null && param.args.length > 0 && param.args[0] instanceof Integer) {
                        int state = (Integer) param.args[0];
                        isKeyguard = (state == 1);
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked StatusBarStateControllerImpl");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "StateController Hook failed: " + t.getMessage());
        }

        // 2. 直接 Hook 通知单行卡片 (ExpandableNotificationRow) 的布局更新，安全隐藏非图标元素
        try {
            Class<?> rowClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl
            );
            XposedBridge.hookAllMethods(rowClass, "onLayout", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup row = (ViewGroup) param.thisObject;
                        if (isKeyguard) {
                            // 锁屏状态：隐藏背景与所有文本，仅保留图标
                            row.setBackgroundColor(Color.TRANSPARENT);
                            filterViewsForLockscreen(row, true);
                        } else {
                            // 解锁或下拉通知栏：恢复完整卡片显示
                            filterViewsForLockscreen(row, false);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked ExpandableNotificationRow");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Row Hook failed: " + t.getMessage());
        }
    }

    // 递归控制卡片内部子视图：锁屏时隐藏所有 TextView 和卡片背景，仅保留 ImageView 图标
    private void filterViewsForLockscreen(View view, boolean hideDetails) {
        if (view instanceof TextView) {
            view.setVisibility(hideDetails ? View.INVISIBLE : View.VISIBLE);
        } else if (view instanceof ImageView) {
            // 保留应用图标可见
            view.setVisibility(View.VISIBLE);
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            if (hideDetails && vg.getBackground() != null) {
                vg.getBackground().setAlpha(0);
            } else if (!hideDetails && vg.getBackground() != null) {
                vg.getBackground().setAlpha(255);
            }
            for (int i = 0; i < vg.getChildCount(); i++) {
                filterViewsForLockscreen(vg.getChildAt(i), hideDetails);
            }
        }
    }
}
