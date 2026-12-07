package in.otrail;

import android.app.Activity;
import android.view.MotionEvent;
import java.util.function.Predicate;

/** A one-finger inward swipe from the right side opens the extension list. */
final class ExtensionsSwipe {
  private float startX, startY;
  private boolean tracking;
  static boolean startsInBand(float x, int width, float density) {
    return width > 0 && x >= width - Math.min(width / 3f, 96 * density);
  }
  static boolean opens(float left, float vertical, float density) {
    return left >= 64 * density && left > 2 * Math.abs(vertical);
  }

  boolean dispatch(Activity owner, MotionEvent event, Predicate<MotionEvent> forward) {
    float density = owner.getResources().getDisplayMetrics().density;
    float x = event.getX(), y = event.getY();
    int action = event.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      int width = owner.getWindow().getDecorView().getWidth();
      tracking = startsInBand(x, width, density);
      startX = x;
      startY = y;
    } else if (event.getPointerCount() != 1 || action == MotionEvent.ACTION_CANCEL ||
               Math.abs(y - startY) > 40 * density) {
      tracking = false;
    } else if (action == MotionEvent.ACTION_UP) {
      boolean open = tracking && opens(startX - x, y - startY, density);
      tracking = false;
      if (open) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        try { forward.test(cancel); } finally { cancel.recycle(); }
        ModuleHost.settings(owner);
        return true;
      }
    }
    return forward.test(event);
  }
}
