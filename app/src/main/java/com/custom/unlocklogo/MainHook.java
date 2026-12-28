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

    private static class WidgetBounds {
        int left = -1;
        int right = -1;
        int bottom = -1;
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        ClassLoader cl = lpparam.classLoader;

        // 1. 阻断锁屏状态下单行通知卡片绘制
        try {
            Class<?> rowClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl
            );
            XC_MethodHook skipDrawHook = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        View row = (View) param.thisObject;
                        if (isPureLockscreen(row.getContext())) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            };
            XposedBridge.hookAllMethods(rowClass, "dispatchDraw", skipDrawHook);
            XposedBridge.hookAllMethods(rowClass, "onDraw", skipDrawHook);
            XposedBridge.log(TAG + "Hooked ExpandableNotificationRow successfully");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Row Hook error: " + t.getMessage());
        }

        // 2. 阻断通知卡片背景绘制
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

        // 3. 动态追踪时间/天气插件位置（左上/居中/右上），自动匹配对齐方式与垂直间距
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
                        int screenHeight = ctx.getResources().getDisplayMetrics().heightPixels;

                        List<Drawable> appIcons = new ArrayList<>();
                        Set<String> seenPackages = new HashSet<>();

                        for (int i = 0; i < stackLayout.getChildCount(); i++) {
                            View child = stackLayout.getChildAt(i);
                            if (child.getClass().getName().contains("ExpandableNotificationRow")
                                    && child.getVisibility() == View.VISIBLE) {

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

                        WidgetBounds wb = new WidgetBounds();
                        scanClockAndWeatherViews(stackLayout.getRootView(), screenWidth, screenHeight, wb, 0);

                        int targetScreenX;
                        int targetScreenY;

                        if (wb.bottom > 0 && wb.left >= 0 && wb.right > wb.left) {
                            targetScreenY = wb.bottom + (int) (iconSize * 1.5f);
                            int widgetCenterX = (wb.left + wb.right) / 2;

                            if (widgetCenterX < screenWidth * 0.42f) {
                                targetScreenX = Math.max((int) (24 * density), wb.left);
                            } else if (widgetCenterX > screenWidth * 0.58f) {
                                int rightEdge = Math.min(screenWidth - (int) (24 * density), wb.right);
                                targetScreenX = rightEdge - totalWidth;
                            } else {
                                targetScreenX = (screenWidth - totalWidth) / 2;
                            }
                        } else {
                            targetScreenX = (screenWidth - totalWidth) / 2;
                            targetScreenY = (int) (screenHeight * 0.35f);
                        }

                        int startX = targetScreenX - stackLoc[0];
                        int startY = targetScreenY - stackLoc[1];

                        for (int i = 0; i < count; i++) {
                            Drawable d = appIcons.get(i);
                            int left = startX + i * (iconSize + itemSpacing);
                            d.setBounds(left, startY, left + iconSize, startY + iconSize);
                            d.draw(canvas);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "Draw error: " + t.getMessage());
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked NSSL dispatchDraw successfully");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "NSSL Hook error: " + t.getMessage());
        }
    }

    private void scanClockAndWeatherViews(View view, int screenW, int screenH, WidgetBounds wb, int depth) {
        if (view == null || view.getVisibility() != View.VISIBLE || depth > 8) return;

        String idName = "";
        try {
            if (view.getId() != View.NO_ID) {
                idName = view.getResources().getResourceEntryName(view.getId()).toLowerCase();
            }
        } catch (Throwable ignored) {}

        String clsName = view.getClass().getSimpleName().toLowerCase();
        if (idName.contains("clock") || idName.contains("weather") || idName.contains("lunar")
                || idName.contains("keyguard_status") || clsName.contains("miuickock") || clsName.contains("clock")) {
            if (view.getHeight() > 0 && view.getWidth() > 0) {
                int[] loc = new int[2];
                view.getLocationOnScreen(loc);
                int bottom = loc[1] + view.getHeight();
                if (bottom > screenH * 0.12f && bottom < screenH * 0.55f) {
                    if (bottom > wb.bottom) wb.bottom = bottom;
                    if (wb.left == -1 || loc[0] < wb.left) wb.left = loc[0];
                    if (loc[0] + view.getWidth() > wb.right) wb.right = loc[0] + view.getWidth();
                }
            }
        }

        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scanClockAndWeatherViews(vg.getChildAt(i), screenW, screenH, wb, depth + 1);
            }
        }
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
            ImageView iv = (ImageView) view;if (iv.getDrawable() != null && iv.getWidth() >= 22 * density && iv.getHeight() >= 22 * density) {
int[] loc = new int[2];
iv.getLocationOnScreen(loc);
int posX = loc[0];
if (posX < 90 * density) {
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
