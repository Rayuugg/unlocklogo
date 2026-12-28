package com.custom.unlocklogo;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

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

        // 1. 阻断锁屏状态下单行通知卡片绘制（零闪烁）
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
        } catch (Throwable ignored) {}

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

        // 3. 动态追踪时间 + 农历 + 天气所有文字与组件的最底端，自动左/中/右对齐并留出 1.5 倍图标间距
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

                        Rect stackRect = new Rect();
                        stackLayout.getGlobalVisibleRect(stackRect);

                        WidgetBounds wb = new WidgetBounds();
                        scanClockAndLunarViews(stackLayout.getRootView(), stackLayout, screenWidth, screenHeight, wb, 0);

                        int targetScreenX;
                        int targetScreenY;

                        if (wb.bottom > 0 && wb.left >= 0 && wb.right > wb.left) {
                            // 严格在时钟 + 农历/天气最底端下方留出 1.5 个图标高度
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
                            targetScreenY = (int) (screenHeight * 0.36f);
                        }

                        int startX = targetScreenX - stackRect.left;
                        int startY = targetScreenY - stackRect.top;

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
        } catch (Throwable ignored) {}
    }

    // 扫描锁屏上半部分所有可见的时钟、日期、农历和天气控件（排除通知容器自身内部视图）
    private void scanClockAndLunarViews(View view, View ignoreSubtree, int screenW, int screenH, WidgetBounds wb, int depth) {
        if (view == null || view == ignoreSubtree || view.getVisibility() != View.VISIBLE || depth > 10) return;

        boolean isCandidate = false;
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.length() > 0) {
                isCandidate = true;
            }
        } else {
            String idName = "";
            try {
                if (view.getId() != View.NO_ID) {
                    idName = view.getResources().getResourceEntryName(view.getId()).toLowerCase();
                }
            } catch (Throwable ignored) {}
            String clsName = view.getClass().getSimpleName().toLowerCase();
            if (idName.contains("clock") || idName.contains("weather") || idName.contains("lunar")
                    || idName.contains("date") || idName.contains("keyguard_status") || clsName.contains("clock")) {
                isCandidate = true;
            }
        }

        if (isCandidate && view.getHeight() > 0 && view.getWidth() > 0) {
            Rect r = new Rect();
            if (view.getGlobalVisibleRect(r)) {
                // 锁屏时钟及农历/天气位于屏幕顶部 8% ~ 50% 区间，排除状态栏（< 8%）和底部提示（> 50%）
                if (r.top >= screenH * 0.08f && r.bottom <= screenH * 0.50f) {
                    if (r.bottom > wb.bottom) wb.bottom = r.bottom;
                    if (wb.left == -1 || r.left < wb.left) wb.left = r.left;
                    if (r.right > wb.right) wb.right = r.right;
                }
            }
        }

        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scanClockAndLunarViews(vg.getChildAt(i), ignoreSubtree, screenW, screenH, wb, depth + 1);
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
        } catch (Throwable ignored) {}return "row_" + fallbackIndex;
}
private Drawable findMainAppIcon(View view, float density) {
if (view instanceof ImageView) {
ImageView iv = (ImageView) view;
if (iv.getDrawable() != null && iv.getWidth() >= 22 * density && iv.getHeight() >= 22 * density) {
Rect r = new Rect();
if (iv.getGlobalVisibleRect(r) && r.left < 90 * density) {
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
