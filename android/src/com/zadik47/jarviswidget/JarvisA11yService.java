package com.zadik47.jarviswidget;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/** Accessibility bridge: reads screen text, takes screenshots and clicks by visible text. */
public class JarvisA11yService extends AccessibilityService {
    private static volatile JarvisA11yService instance;

    public static JarvisA11yService getInstance() {
        return instance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    public String readScreenText() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "";
            StringBuilder builder = new StringBuilder();
            collect(root, builder, 0);
            return builder.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void collect(AccessibilityNodeInfo node, StringBuilder builder, int depth) {
        if (node == null || depth > 40 || builder.length() > 12000) return;
        CharSequence text = node.getText();
        if (text != null && text.length() > 0) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(text.toString().trim());
        }
        CharSequence desc = node.getContentDescription();
        if (desc != null && desc.length() > 0 && (text == null || !desc.toString().contentEquals(text))) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(desc.toString().trim());
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collect(node.getChild(i), builder, depth + 1);
        }
    }

    public boolean clickByText(String query) {
        if (query == null || query.trim().isEmpty()) return false;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(query);
            if (nodes != null) {
                for (AccessibilityNodeInfo node : nodes) {
                    AccessibilityNodeInfo current = node;
                    while (current != null) {
                        if (current.isClickable() && current.isEnabled()) {
                            return current.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        }
                        current = current.getParent();
                    }
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public void captureScreen(BitmapCallback callback) {
        if (Build.VERSION.SDK_INT < 30) {
            callback.onBitmap(null);
            return;
        }
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, getMainExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult result) {
                            Bitmap copy = null;
                            HardwareBuffer buffer = result.getHardwareBuffer();
                            try {
                                Bitmap bitmap = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                                if (bitmap != null) copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
                            } catch (Exception ignored) {
                            } finally {
                                try { buffer.close(); } catch (Exception ignored) {}
                            }
                            callback.onBitmap(copy);
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            callback.onBitmap(null);
                        }
                    });
        } catch (Exception e) {
            callback.onBitmap(null);
        }
    }

    public interface BitmapCallback {
        void onBitmap(Bitmap bitmap);
    }
}
