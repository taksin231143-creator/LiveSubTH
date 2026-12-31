package com.bas.voicekey;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;

/**
 * ตัวช่วยแตะปุ่มบนจอแทนนิ้ว ใช้กดปุ่มส่ง / Enter / ลบ ในแถบข้อความของ Chrome Remote Desktop
 * ไม่ได้ขอสิทธิ์อ่านหน้าจอ (canRetrieveWindowContent = false) ทำได้แค่แตะ
 */
public class TapService extends AccessibilityService {

    private static final int TAP_MS = 30;

    static TapService live;

    static boolean ready() {
        return live != null;
    }

    static boolean tap(float x, float y) {
        if (live == null || x < 0 || y < 0) return false;
        Path p = new Path();
        p.moveTo(x, y);
        return live.dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, TAP_MS)).build(), null, null);
    }

    @Override
    protected void onServiceConnected() {
        live = this;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        live = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        live = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}
