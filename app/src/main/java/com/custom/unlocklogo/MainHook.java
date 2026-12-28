package com.custom.unlocklogo;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {
    private static final String TAG = "[unlocklogo] ";
    private static boolean isKeyguard = false;
    private static LinearLayout iconRowContainer = null;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"com.android.systemui".equals(lpparam.packageName)) return;

        ClassLoader cl = lpparam.classLoader;

        // 1. 实时监听锁屏状态变化 (StatusBarState: 1 = KEYGUARD 锁屏, 0 = SHADE 桌面/下拉栏, 2 = SHADE_LOCKED 锁屏下拉)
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

        // 2. 拦截通知列表容器 (NotificationStackScrollLayout) 的布局与绘制，在锁屏状态下提取所有通知图标并隐藏大卡片
        try {
            Class<?> nsslClass = XposedHelpers.findClass(
                "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout", cl
            );

            XposedBridge.hookAllMethods(nsslClass, "onLayout", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    ViewGroup stackLayout = (ViewGroup) param.thisObject;
                    Context ctx = stackLayout.getContext();

                    // 初始化横向图标栏容器（挂载在通知列表顶部）
                    if (iconRowContainer == null) {
                        iconRowContainer = new LinearLayout(ctx);
                        iconRowContainer.setOrientation(LinearLayout.HORIZONTAL);
                        iconRowContainer.setGravity(Gravity.CENTER);
                        int pad = (int) (8 * ctx.getResources().getDisplayMetrics().density);
                        iconRowContainer.setPadding(pad, pad, pad, pad);
                    }

                    if (iconRowContainer.getParent() != stackLayout) {
                        if (iconRowContainer.getParent() instanceof ViewGroup) {
                            ((ViewGroup) iconRowContainer.getParent()).removeView(iconRowContainer);
                        }
                        stackLayout.addView(iconRowContainer, 0, new ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ));
                    }

                    if (!isKeyguard) {
                        // 非锁屏状态（桌面下拉通知栏或解锁后）：隐藏横向图标栏，恢复所有通知卡片正常显示
                        iconRowContainer.setVisibility(View.GONE);
                        for (int i = 0; i < stackLayout.getChildCount(); i++) {
                            View child = stackLayout.getChildAt(i);
                            if (child != iconRowContainer && child.getClass().getName().contains("ExpandableNotificationRow")) {
                                child.setAlpha(1.0f);
                            }
                        }
                        return;
                    }

                    // 锁屏状态下：收集所有活跃通知卡片的图标，并将原卡片设为透明（保留点击区域或彻底折叠）
                    List<Drawable> icons = new ArrayList<>();
                    for (int i = 0; i < stackLayout.getChildCount(); i++) {
                        View child = stackLayout.getChildAt(i);
                        if (child == iconRowContainer) continue;

                        if (child.getClass().getName().contains("ExpandableNotificationRow") && child.getVisibility() == View.VISIBLE) {
                            Drawable iconDrawable = extractNotificationIcon(child);
                            if (iconDrawable != null) {
                                icons.add(iconDrawable);
                            }
                            // 隐藏卡片视觉内容（文字、背景框）
                            child.setAlpha(0.0f);
                        }
                    }

                    // 渲染横向小图标栏
                    iconRowContainer.removeAllViews();
                    if (icons.isEmpty()) {
                        iconRowContainer.setVisibility(View.GONE);
                    } else {
                        iconRowContainer.setVisibility(View.VISIBLE);
                        int iconSize = (int) (26 * ctx.getResources().getDisplayMetrics().density);
                        int margin = (int) (6 * ctx.getResources().getDisplayMetrics().density);

                        for (Drawable d : icons) {
                            ImageView iv = new ImageView(ctx);
                            iv.setImageDrawable(d);
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(iconSize, iconSize);
                            lp.setMargins(margin, 0, margin, 0);
                            iconRowContainer.addView(iv, lp);
                        }
                    }
                }
            });
            XposedBridge.log(TAG + "Hooked NotificationStackScrollLayout.onLayout");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "NSSL Hook failed: " + t.getMessage());
        }
    }

    // 递归提取通知卡片内部的应用图标 Drawable
    private Drawable extractNotificationIcon(View root) {
        if (root instanceof ImageView) {
            ImageView iv = (ImageView) root;
            if (iv.getDrawable() != null && iv.getWidth() > 0 && iv.getHeight() > 0) {
                return iv.getDrawable();
            }
        } else if (root instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                Drawable d = extractNotificationIcon(vg.getChildAt(i));
                if (d != null) return d;
            }
        }
        return null;
    }
}
