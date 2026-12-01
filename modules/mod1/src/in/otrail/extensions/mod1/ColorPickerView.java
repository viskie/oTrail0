package in.otrail.extensions.mod1;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Compact full-spectrum picker: a saturation/value square for the current hue
 * plus a hue strip. Both are large enough for a thumb and are drawn without
 * bitmaps so the module stays small.
 */
final class ColorPickerView extends View {
  interface Listener {
    void onColor(int color);
  }

  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF square = new RectF();
  private final RectF strip = new RectF();
  private final float[] hsv = {0f, 0f, 1f};

  private Listener listener;
  private boolean dragSquare, dragStrip;

  ColorPickerView(Context context) {
    super(context);
    setFocusable(true);
  }

  void setListener(Listener value) {
    listener = value;
  }

  void setColor(int color) {
    Color.colorToHSV(color, hsv);
    invalidate();
  }

  int color() {
    return Color.HSVToColor(hsv);
  }

  @Override protected void onDraw(Canvas canvas) {
    float width = getWidth();
    float height = getHeight();
    if (width <= 0 || height <= 0) return;
    float radius = dp(6);
    float gap = dp(8);
    float stripHeight = Math.max(dp(16), height * 0.14f);

    square.set(0, 0, width, Math.max(dp(40), height - stripHeight - gap));
    strip.set(0, square.bottom + gap, width, height);

    paint.setShader(new LinearGradient(square.left, 0, square.right, 0, 0xffffffff,
        Color.HSVToColor(new float[]{hsv[0], 1f, 1f}), Shader.TileMode.CLAMP));
    canvas.drawRoundRect(square, radius, radius, paint);
    paint.setShader(new LinearGradient(0, square.top, 0, square.bottom, 0x00000000,
        0xff000000, Shader.TileMode.CLAMP));
    canvas.drawRoundRect(square, radius, radius, paint);

    paint.setShader(new LinearGradient(strip.left, 0, strip.right, 0, new int[]{
        0xffff0000, 0xffffff00, 0xff00ff00, 0xff00ffff, 0xff0000ff, 0xffff00ff, 0xffff0000},
        null, Shader.TileMode.CLAMP));
    canvas.drawRoundRect(strip, radius, radius, paint);
    paint.setShader(null);

    float sx = square.left + hsv[1] * square.width();
    float sy = square.top + (1f - hsv[2]) * square.height();
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(dp(2.5f));
    paint.setColor(0xffffffff);
    canvas.drawCircle(sx, sy, dp(7), paint);
    paint.setStrokeWidth(dp(1));
    paint.setColor(0xcc000000);
    canvas.drawCircle(sx, sy, dp(9), paint);

    float hx = strip.left + (hsv[0] / 360f) * strip.width();
    paint.setStrokeWidth(dp(2));
    paint.setColor(0xffffffff);
    canvas.drawRoundRect(new RectF(hx - dp(4), strip.top, hx + dp(4), strip.bottom),
        dp(3), dp(3), paint);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(0xcc000000);
    canvas.drawRoundRect(new RectF(hx - dp(2), strip.top, hx + dp(2), strip.bottom),
        dp(2), dp(2), paint);
  }

  @Override public boolean onTouchEvent(MotionEvent event) {
    float x = event.getX();
    float y = event.getY();
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        dragStrip = y >= strip.top;
        dragSquare = !dragStrip;
        // fall through
      case MotionEvent.ACTION_MOVE:
        if (dragStrip) {
          hsv[0] = Math.min(359.9f, 360f * clamp(x / Math.max(1f, strip.width())));
        } else {
          hsv[1] = clamp((x - square.left) / Math.max(1f, square.width()));
          hsv[2] = 1f - clamp((y - square.top) / Math.max(1f, square.height()));
        }
        invalidate();
        if (listener != null) listener.onColor(color());
        return true;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        dragSquare = dragStrip = false;
        return true;
      default:
        return super.onTouchEvent(event);
    }
  }

  private static float clamp(float value) {
    return Math.max(0f, Math.min(1f, value));
  }

  private float dp(float value) {
    return value * getResources().getDisplayMetrics().density;
  }
}
