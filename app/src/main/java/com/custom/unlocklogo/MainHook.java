package com.custom.unlocklogo;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Canvas;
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

        // 1. 拦截通知单行卡片 (ExpandableNotificationRow) 的每次重绘 (dispatchDraw)
        // 相比 onLayout，dispatchDraw 在每次屏幕刷新时都会触发，能防止小米代码把文字重新改回可见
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
                        
                        // 使用系统级 KeyguardManager 判断当前是否处于锁屏状态，且通知面板未展开
                        boolean locked = (km != null && km.isKeyguardLocked());
                        boolean isExpanded = false;
                        try {
                            isExpanded = (boolean) XposedHelpers.callMethod(row, "isExpanded");
                        } catch (Throwable ignored) {}

                        if (locked && !isExpanded) {
                            processRowViews(row, true);
                        } else {
                            processRowViews(row, false);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked ExpandableNotificationRow.dispatchDraw successfully");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Row Hook failed: " + t.getMessage());
        }

        // 2. 强制拦截 MIUI 锁屏通知背景绘制，让锁屏上的通知卡片背景彻底透明
        try {
            Class<?> activatableViewClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.ActivatableNotificationView", cl
            );
            XposedBridge.hookAllMethods(activatableViewClass, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View v = (View) param.thisObject;
                        KeyguardManager km = (KeyguardManager) v.getContext().getSystemService(Context.KEYGUARD_SERVICE);
                        if (km != null && km.isKeyguardLocked()) {
                            // 锁屏时跳过卡片半透明白/黑底色绘制
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.log(TAG + "Hooked ActivatableNotificationView.onDraw");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Background Hook skipped: " + t.getMessage());
        }
    }

    // 递归处理通知卡片内部控件：锁屏时隐藏所有文字和分隔线，仅保留图标 ImageView
    private void processRowViews(View view, boolean iconOnly) {
        if (view instanceof TextView) {
            int target = iconOnly ? View.INVISIBLE : View.VISIBLE;
            if (view.getVisibility() != target) {
                view.setVisibility(target);
            }
        } else if (view instanceof ImageView) {
            // 排除右侧展开箭头等小图标，保留应用主图标可见
            if (view.getVisibility() != View.VISIBLE) {
                view.setVisibility(View.VISIBLE);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            if (vg.getBackground() != null) {
                vg.getBackground().setAlpha(iconOnly ? 0 : 255);
            }
            for (int i = 0; i < vg.getChildCount(); i++) {
                processRowViews(vg.getChildAt(i), iconOnly);
            }
        }
    }
}
