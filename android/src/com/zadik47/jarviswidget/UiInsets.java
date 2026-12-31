package com.zadik47.jarviswidget;

import android.app.Activity;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

final class UiInsets {
    private UiInsets() {}

    static void apply(Activity activity, int rootId) {
        final View root = activity.findViewById(rootId);
        if (root == null) return;
        final int pl = root.getPaddingLeft();
        final int pt = root.getPaddingTop();
        final int pr = root.getPaddingRight();
        final int pb = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(pl, pt + top, pr, pb + bottom);
            return insets;
        });
        root.requestApplyInsets();
    }
}
