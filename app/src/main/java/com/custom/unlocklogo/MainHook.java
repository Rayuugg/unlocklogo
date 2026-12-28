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
    private static volatile int cachedLeft = -1;
    private static volatile int cachedRight = -1;
    private static volatile int cachedBottom = -1;
    private static volatile long lastResetTime = 0;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        ClassLoader cl = lpparam.classLoader;

        // 1. 仅在时钟/农历/天气文本布局变动时缓存边界（零卡顿、绝不卡米）
        try {
            XposedBridge.hookAllMethods(TextView.class, "onLayout", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        TextView tv = (TextView) param.thisObject;
                        if (tv.getVisibility() != View.VISIBLE || tv.getText() == null || tv.getText().length() == 0) return;

                        Context ctx = tv.getContext();
                        if (!isPureLockscreen(ctx)) return;

                        // 防止被通知列表内部的文字干扰
                        View p = (View) tv.getParent();
                        for (int step = 0; step < 6 && p != null; step++) {
                            if (p.getClass().getName().contains("ExpandableNotificationRow")) return;
                            p = (p.getParent() instanceof View) ? (View) p.getParent() : null;
                        }

                        Rect r = new Rect();
                        if (tv.getGlobalVisibleRect(r)) {
                            int screenH = ctx.getResources().getDisplayMetrics().heightPixels;
                            if (r.top >= screenH * 0.08f && r.bottom <= screenH * 0.52f) {
                                long now = System.currentTimeMillis();
                                if (now - lastResetTime > 2000) {
                                    cachedLeft = r.left;
                                    cachedRight = r.right;
                                    cachedBottom = r.bottom;
                                    lastResetTime = now;
                                } else {
                                    if (cachedLeft == -1 || r.left < cachedLeft) cachedLeft = r.left;
                                    if (r.right > cachedRight) cachedRight = r.right;
                                    if (r.bottom > cachedBottom) cachedBottom = r.bottom;
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}

        // 2. 阻断锁屏通知卡片绘制（零闪烁）
        try {
            Class<?> rowClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", cl
            );
            XC_MethodHook skipDraw = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (isPureLockscreen(((View) param.thisObject).getContext())) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            };
            XposedBridge.hookAllMethods(rowClass, "dispatchDraw", skipDraw);
            XposedBridge.hookAllMethods(rowClass, "onDraw", skipDraw);
        } catch (Throwable ignored) {}

        // 3. 阻断卡片背景绘制
        try {
            Class<?> bgClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.row.NotificationBackgroundView", cl
            );
            XposedBridge.hookAllMethods(bgClass, "onDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (isPureLockscreen(((View) param.thisObject).getContext())) {
                            param.setResult(null);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}

        // 4. 直接读取缓存坐标绘制横向通知图标栏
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
                        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
                        int screenH = ctx.getResources().getDisplayMetrics().heightPixels;

                        List<Drawable> icons = new ArrayList<>();
                        Set<String> seen = new HashSet<>();

                        for (int i = 0; i < stackLayout.getChildCount(); i++) {
                            View child = stackLayout.getChildAt(i);
                            if (child.getClass().getName().contains("ExpandableNotificationRow")
                                    && child.getVisibility() == View.VISIBLE) {
                                String key = getPkgKey(child, i);
                                if (seen.contains(key)) continue;

                                Drawable d = findMainIcon(child, density);
                                if (d != null) {
                                    seen.add(key);
                                    icons.add(d);
                                }
                            }
                        }

                        if (icons.isEmpty()) return;

                        int count = Math.min(icons.size(), 7);
                        int iconSize = (int) (32 * density);
                        int spacing = (int) (12 * density);
                        int totalW = count * iconSize + (count - 1) * spacing;

                        Rect stackRect = new Rect();
                        stackLayout.getGlobalVisibleRect(stackRect);

                        int targetX;
                        int targetY;

                        if (cachedBottom > 0 && cachedLeft >= 0 && cachedRight > cachedLeft) {
                            targetY = cachedBottom + (int) (iconSize * 1.5f);
                            int centerX = (cachedLeft + cachedRight) / 2;

                            if (centerX < screenW * 0.42f) {
                                targetX = Math.max((int) (24 * density), cachedLeft);
                            } else if (centerX > screenW * 0.58f) {
                                targetX = Math.min(screenW - (int) (24 * density), cachedRight) - totalW;
                            } else {
                                targetX = (screenW - totalW) / 2;
                            }
                        } else {
                            targetX = (screenW - totalW) / 2;
                            targetY = (int) (screenH * 0.36f);
                        }

                        int startX = targetX - stackRect.left;
                        int startY = targetY - stackRect.top;

                        for (int i = 0; i < count; i++) {
                            Drawable d = icons.get(i);
                            int left = startX + i * (iconSize + spacing);
                            d.setBounds(left, startY, left + iconSize, startY + iconSize);
                            d.draw(canvas);
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    private boolean isPureLockscreen(Context ctx) {
        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        return (km != null && km.isKeyguardLocked());
    }

    private String getPkgKey(View row, int fallback) {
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
        return "r_" + fallback;
    }

    private Drawable findMainIcon(View view, float density) {
        if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            if (iv.getDrawable() != null && iv.getWidth() >= 22 * density && iv.getHeight() >= 22 * density) {
                Rect r = new Rect();
                if (iv.getGlobalVisibleRect(r) && r.left < 90 * density) {
                    return iv.getDrawable();
                }}
} else if (view instanceof ViewGroup) {
ViewGroup vg = (ViewGroup) view;
for (int i = 0; i < vg.getChildCount(); i++) {
Drawable d = findMainIcon(vg.getChildAt(i), density);
if (d != null) return d;
}
}
return null;
}
}
