package com.custom.unlocklogo;

import android.app.KeyguardManager;
import android.content.Context;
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

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        ClassLoader cl = lpparam.classLoader;

        // 1. 隐藏 MIUI 锁屏通知的白色半透明卡片背景层
        try {
            Class<?> bgViewClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.NotificationBackgroundView", cl
            );
            XposedBridge.hookAllMethods(bgViewClass, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View v = (View) param.thisObject;
                        KeyguardManager km = (KeyguardManager) v.getContext().getSystemService(Context.KEYGUARD_SERVICE);
                        if (km != null && km.isKeyguardLocked()) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}

        // 2. 拦截通知单行卡片重绘，隐藏所有文字和右半屏状态杂标，完整保留左半屏应用图标
        try {
            Class<?> rowClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl
            );
            XposedBridge.hookAllMethods(rowClass, "dispatchDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup row = (ViewGroup) param.thisObject;
                        Context ctx = row.getContext();
                        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);

                        boolean locked = (km != null && km.isKeyguardLocked());
                        int screenWidth = ctx.getResources().getDisplayMetrics().widthPixels;

                        processRowViews(row, locked, screenWidth);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    private void processRowViews(View view, boolean iconOnly, int screenWidth) {
        String className = view.getClass().getName();

        if (className.contains("NotificationBackgroundView")) {
            int target = iconOnly ? View.INVISIBLE : View.VISIBLE;
            if (view.getVisibility() != target) view.setVisibility(target);
            return;
        }

        if (view instanceof TextView) {
            int target = iconOnly ? View.INVISIBLE : View.VISIBLE;
            if (view.getVisibility() != target) view.setVisibility(target);
        } else if (view instanceof ImageView) {
            if (!iconOnly) {
                if (view.getVisibility() != View.VISIBLE) view.setVisibility(View.VISIBLE);
                return;
            }
            // 只要图标中心点位于屏幕左侧 1/3 区域内，一律视为应用主图标予以保留；右半屏的警告标/展开箭头全部隐藏
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            boolean isLeftAppIcon = (loc[0] < screenWidth / 3);

            int target = isLeftAppIcon ? View.VISIBLE : View.INVISIBLE;
            if (view.getVisibility() != target) {
                view.setVisibility(target);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            if (vg.getBackground() != null) {
                vg.getBackground().setAlpha(iconOnly ? 0 : 255);
            }
            for (int i = 0; i < vg.getChildCount(); i++) {
                processRowViews(vg.getChildAt(i), iconOnly, screenWidth);
            }
        }
    }
}
