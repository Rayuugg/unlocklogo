package com.custom.unlocklogo;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

        // 1. 彻底阻断单行通知卡片 (ExpandableNotificationRow) 的一切绘制（包括背景、文字、入场动画）
        // 锁屏状态下直接跳过整个卡片的 Canvas 绘制，100% 杜绝首帧或动画期间闪现通知内容
        try {
            Class<?> rowClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl
            );
            XposedBridge.hookAllMethods(rowClass, "dispatchDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View row = (View) param.thisObject;
                        if (isPureLockscreen(row.getContext())) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            XposedBridge.hookAllMethods(rowClass, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View row = (View) param.thisObject;
                        if (isPureLockscreen(row.getContext())) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}

        // 2. 阻断通知卡片背景层绘制（双保险）
        try {
            Class<?> bgViewClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.NotificationBackgroundView", cl
            );
            XposedBridge.hookAllMethods(bgViewClass, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View v = (View) param.thisObject;
                        if (isPureLockscreen(v.getContext())) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}

        // 3. 在通知列表容器画布上，于时钟插件下方 1.5 个图标高度处横向居中绘制各应用图标
        try {
            Class<?> nsslClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout", cl
            );

            XposedBridge.hookAllMethods(nsslClass, "dispatchDraw", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup stackLayout = (ViewGroup) param.thisObject;
                        Context ctx = stackLayout.getContext();
                        if (!isPureLockscreen(ctx)) return;

                        Canvas canvas = (Canvas) param.args[0];
                        float density = ctx.getResources().getDisplayMetrics().density;
                        int screenWidth = ctx.getResources().getDisplayMetrics().widthPixels;

                        List<Drawable> appIcons = new ArrayList<>();
                        Set<String> seenPackages = new HashSet<>();
                        int firstVisibleRowTop = -1;

                        for (int i = 0; i < stackLayout.getChildCount(); i++) {
                            View child = stackLayout.getChildAt(i);
                            if (child.getClass().getName().contains("ExpandableNotificationRow")
                                    && child.getVisibility() == View.VISIBLE) {

                                if (firstVisibleRowTop == -1) {
                                    firstVisibleRowTop = child.getTop();
                                }

                                String pkgKey = getNotificationPackageKey(child, i);
                                if (seenPackages.contains(pkgKey)) continue;

                                Drawable icon = findMainAppIcon(child, density);
                                if (icon != null) {
                                    seenPackages.add(pkgKey);
                                    appIcons.add(icon);
                                }
                            }
                        }

                        if (appIcons.isEmpty()) return;

                        int count = Math.min(appIcons.size(), 7);
                        int iconSize = (int) (32 * density);
                        int itemSpacing = (int) (12 * density);

                        int totalWidth = count * iconSize + (count - 1) * itemSpacing;
                        int[] stackLoc = new int[2];
                        stackLayout.getLocationOnScreen(stackLoc);

                        int startX = (screenWidth - totalWidth) / 2 - stackLoc[0];
                        int baseTop = (firstVisibleRowTop > 0) ? firstVisibleRowTop : (int) (210 * density - stackLoc[1]);
                        int startY = baseTop + (int) (iconSize * 1.5f);

                        for (int i = 0; i < count; i++) {
                            Drawable d = appIcons.get(i);
                            int left = startX + i * (iconSize + itemSpacing);
                            int top = startY;
                            d.setBounds(left, top, left + iconSize, top + iconSize);
                            d.draw(canvas);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "Draw error: " + t.getMessage());
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private boolean isPureLockscreen(Context ctx) {
        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        return (km != null && km.isKeyguardLocked());
    }

    private String getNotificationPackageKey(View row, int fallbackIndex) {
        try {
            Object entry = XposedHelpers.callMethod(row, "getEntry");
            if (entry != null) {
                Object sbn = XposedHelpers.callMethod(entry, "getSbn");
                if (sbn != null) {
                    String pkg = (String) XposedHelpers.callMethod(sbn, "getPackageName");
                    if (pkg != null) return pkg;
                }
            }
        } catch (Throwable ignored) {}
        return "row_" + fallbackIndex;
    }

    private Drawable findMainAppIcon(View view, float density) {
        if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            if (iv.getDrawable() != null && iv.getWidth() >= 22 * density && iv.getHeight() >= 22 * density) {
                int[] loc = new int[2];
                iv.getLocationOnScreen(loc);
                if (loc[0] < 90 * density) {
                    return iv.getDrawable();
                }
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                Drawable d = findMainAppIcon(vg.getChildAt(i), density);
                if (d != null) return d;
            }
        }
        return null;
    }
}
