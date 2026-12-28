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

        // 1. 彻底隐藏 MIUI 锁屏通知的白色半透明卡片背景层 (NotificationBackgroundView)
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
                            // 锁屏时直接跳过背景框绘制，让背景完全透明
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked NotificationBackgroundView.onDraw");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "BackgroundView Hook skipped: " + t.getMessage());
        }

        // 2. 拦截通知单行卡片重绘，隐藏所有文字、展开箭头及右侧状态小图标，只留最左侧应用主图标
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
                        float density = ctx.getResources().getDisplayMetrics().density;

                        if (locked) {
                            processRowViews(row, true, density);
                        } else {
                            processRowViews(row, false, density);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked ExpandableNotificationRow.dispatchDraw");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Row Hook failed: " + t.getMessage());
        }
    }

    private void processRowViews(View view, boolean iconOnly, float density) {
        String className = view.getClass().getName();

        // 如果是背景图层直接控制可见性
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
            // 判断是否为最左侧的应用主图标：主图标通常宽度大于 20dp 且位于屏幕左侧区域 (X 坐标小于 120dp)
            int[] loc = new int[2];
            view.getLocationOnScreen(loc);
            boolean isMainAppIcon = (view.getWidth() >= 20 * density) && (loc[0] < 120 * density);

            int target = isMainAppIcon ? View.VISIBLE : View.INVISIBLE;
            if (view.getVisibility() != target) {
                view.setVisibility(target);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            if (vg.getBackground() != null) {
                vg.getBackground().setAlpha(iconOnly ? 0 : 255);
            }
            for (int i = 0; i < vg.getChildCount(); i++) {
                processRowViews(vg.getChildAt(i), iconOnly, density);
            }
        }
    }
}
