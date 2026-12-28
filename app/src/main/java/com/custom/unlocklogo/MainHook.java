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

        // 1. 隐藏原通知卡片的白色半透明背景层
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

        // 2. 拦截通知列表容器绘制：在时钟插件下方 1.5 个图标高度处，横向居中向两边对称展开图标
        try {
            Class<?> nsslClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout", cl
            );

            XposedBridge.hookAllMethods(nsslClass, "dispatchDraw", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup stackLayout = (ViewGroup) param.thisObject;
                        Context ctx = stackLayout.getContext();
                        boolean pureLockscreen = isPureLockscreen(ctx);

                        for (int i = 0; i < stackLayout.getChildCount(); i++) {
                            View child = stackLayout.getChildAt(i);
                            if (child.getClass().getName().contains("ExpandableNotificationRow")) {
                                float targetAlpha = pureLockscreen ? 0.0f : 1.0f;
                                if (child.getAlpha() != targetAlpha) {
                                    child.setAlpha(targetAlpha);
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        ViewGroup stackLayout = (ViewGroup) param.thisObject;
                        Context ctx = stackLayout.getContext();
                        if (!isPureLockscreen(ctx)) return;

                        Canvas canvas = (Canvas) param.args[0];
                        float density = ctx.getResources().getDisplayMetrics().density;
                        int screenWidth = ctx.getResources().getDisplayMetrics().widthPixels;

                        // 收集所有活跃通知的应用主图标（按包名自动去重）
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

                        // 图标大小 32dp，图标之间横向间距 12dp
                        int count = Math.min(appIcons.size(), 7);
                        int iconSize = (int) (32 * density);
                        int itemSpacing = (int) (12 * density);

                        // 计算整体总宽度，以屏幕正中心为基准向左右两边对称展开
                        int totalWidth = count * iconSize + (count - 1) * itemSpacing;
                        int[] stackLoc = new int[2];
                        stackLayout.getLocationOnScreen(stackLoc);

                        int startX = (screenWidth - totalWidth) / 2 - stackLoc[0];

                        // 垂直距离：以原生第一条通知紧贴时间插件下方的起始高度为基准，向下再留出 1.5 个图标高度（介于 1~2 个图标大小）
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
