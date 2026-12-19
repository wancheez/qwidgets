package ru.q05local.stockcard;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** Hands vertical scrolling to the launcher while native controls receive ordinary taps. */
final class EmbeddedTouchFrame extends FrameLayout {
    private final Runnable transferToLauncher;
    private final int slop;
    private float downX, downY;
    private boolean scrolling;

    EmbeddedTouchFrame(Context context, Runnable transferToLauncher) {
        super(context);
        this.transferToLauncher = transferToLauncher;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            scrolling = false;
        }
        if (scrolling) return true; // The input dispatcher cancels the old target after transfer.
        if (action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
            float dx = Math.abs(event.getX() - downX);
            float dy = Math.abs(event.getY() - downY);
            if (dy > slop && dy >= dx) {
                scrolling = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                try {
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                } finally {
                    cancel.recycle();
                }
                transferToLauncher.run();
                return true;
            }
        }
        return super.dispatchTouchEvent(event) || action == MotionEvent.ACTION_DOWN;
    }
}
