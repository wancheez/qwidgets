package ru.q05local.stockcard;

import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;

/** Expands a dial's touch area while letting the original navigation bar handle the gesture. */
final class NativeTabTouch implements View.OnTouchListener {
    interface Bounds {
        boolean find(int position, Rect result);
    }

    private final ViewGroup nativeBar;
    private final Bounds bounds;
    private final int position;
    private final int slop;
    private final Rect hit = new Rect();
    private boolean forwarding;
    private float offsetX;
    private float offsetY;
    private float downX;
    private float downY;

    NativeTabTouch(ViewGroup nativeBar, Bounds bounds, int position) {
        this.nativeBar = nativeBar;
        this.bounds = bounds;
        this.position = position;
        slop = ViewConfiguration.get(nativeBar.getContext()).getScaledTouchSlop();
    }

    @Override public boolean onTouch(View view, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            forwarding = false;
            if (!bounds.find(position, hit) || hit.isEmpty()) return false;
            downX = event.getX();
            downY = event.getY();
            offsetX = hit.exactCenterX() - downX;
            offsetY = hit.exactCenterY() - downY;
            forwarding = dispatch(event, MotionEvent.ACTION_DOWN);
            return forwarding;
        }
        if (!forwarding) return false;
        boolean moved = Math.abs(event.getX() - downX) > slop || Math.abs(event.getY() - downY) > slop;
        boolean cancel = action == MotionEvent.ACTION_CANCEL || moved || event.getPointerCount() != 1;
        if (cancel || action == MotionEvent.ACTION_UP) {
            dispatch(event, cancel ? MotionEvent.ACTION_CANCEL : MotionEvent.ACTION_UP);
            forwarding = false;
        } else if (action == MotionEvent.ACTION_MOVE) {
            dispatch(event, action);
        }
        return true;
    }

    private boolean dispatch(MotionEvent event, int action) {
        MotionEvent adjusted = MotionEvent.obtain(event);
        try {
            adjusted.setAction(action);
            adjusted.offsetLocation(offsetX, offsetY);
            return nativeBar.dispatchTouchEvent(adjusted);
        } finally {
            adjusted.recycle();
        }
    }
}
