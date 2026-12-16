package in.otrail.extensions.cls;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import in.otrail.UiConfig;

/**
 * Shared button factory for downloaded modules and module chrome.
 *
 * <p>Every button starts here. The default style uses the serialized style codes in
 * {@link UiConfig}. A screen with a different look extends this class and overrides the
 * color, radius, size and background hooks. The hooks keep the existing look while one
 * place owns creation.</p>
 */
public class NormalizedButton extends Button {
  public NormalizedButton(Context context) {
    super(context);
  }

  /** Build a button with one of the UiConfig.STYLE_BUTTON_* codes. */
  public static NormalizedButton create(Context context, String text, int styleCode,
      Runnable action) {
    NormalizedButton button = new NormalizedButton(context);
    button.setText(text);
    button.applyStyle(styleCode);
    if (action != null) button.setOnClickListener(view -> action.run());
    return button;
  }

  /** Apply the common defaults and then this class or a subclass look. */
  public final void applyStyle(int styleCode) {
    setAllCaps(false);
    setMinHeight(0);
    setMinimumHeight(0);
    setMinWidth(0);
    setMinimumWidth(0);
    setStateListAnimator(null);
    setBackgroundTintList(null);
    setSoundEffectsEnabled(false);
    style(styleCode);
  }

  /** Override in a subclass to change the look. The style code selects the base design. */
  protected void style(int styleCode) {
    if (styleCode == UiConfig.STYLE_BUTTON_KEY) {
      setTextSize(11);
      setGravity(Gravity.CENTER);
      setIncludeFontPadding(false);
      setTypeface(Typeface.create(UiConfig.BODY_FONT, Typeface.BOLD));
      setPadding(0, 0, 0, 0);
      setTextColor(textColor());
      Drawable background = background(false, true);
      if (background != null) setBackground(background);
      return;
    }
    if (styleCode == UiConfig.STYLE_BUTTON_FAB) {
      setGravity(Gravity.CENTER);
      setIncludeFontPadding(false);
      setTextSize(12);
      setPadding(0, 0, 0, 0);
      setTextColor(textColor());
      Drawable background = background(true, false);
      if (background != null) setBackground(background);
      setElevation(dp(context(), elevationDp()));
      return;
    }
    // Chip and default style.
    setSingleLine(true);
    setTextSize(textSizeSp());
    setTextColor(textColor());
    setPadding(dp(context(), paddingHorizontalDp()), 0,
        dp(context(), paddingHorizontalDp()), 0);
    if (monospace()) setTypeface(Typeface.MONOSPACE);
    Drawable background = background(false, false);
    if (background != null) setBackground(background);
    if (styleCode == UiConfig.STYLE_BUTTON_CHIP) {
      setGravity(Gravity.CENTER);
      setIncludeFontPadding(false);
    }
  }

  protected Context context() {
    return getContext();
  }

  protected int backgroundColor() {
    return UiConfig.MODULE_SURFACE_ALT;
  }

  protected int strokeColor() {
    return UiConfig.MODULE_DIVIDER;
  }

  protected int cornerRadiusDp() {
    return 6;
  }

  protected int strokeWidthDp() {
    return 1;
  }

  protected int textColor() {
    return UiConfig.MODULE_TEXT;
  }

  protected float textSizeSp() {
    return 9;
  }

  protected int paddingHorizontalDp() {
    return 4;
  }

  protected float elevationDp() {
    return 0;
  }

  protected boolean monospace() {
    return false;
  }

  protected boolean oval() {
    return false;
  }

  protected boolean ripple() {
    return false;
  }

  protected int rippleColor() {
    return 0x33000000;
  }

  protected int rippleMaskColor() {
    return backgroundColor();
  }

  protected Drawable background(boolean oval, boolean ripple) {
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(background(oval));
    if (cornerRadiusDp() > 0) frame.setCornerRadius(dp(context(), cornerRadiusDp()));
    if (strokeColor() != 0) frame.setStroke(dp(context(), strokeWidthDp()), strokeColor());
    if (!ripple) return frame;
    return new RippleDrawable(ColorStateList.valueOf(rippleColor()), frame, null);
  }

  protected int background(boolean oval) {
    int color = backgroundColor();
    return color;
  }

  protected static int dp(Context context, int value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }

  protected static int dp(Context context, float value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }

  /** Keep the existing oval shape for floating icon buttons. */
  protected GradientDrawable ovalFrame() {
    GradientDrawable frame = new GradientDrawable();
    frame.setShape(GradientDrawable.OVAL);
    frame.setColor(backgroundColor());
    frame.setStroke(dp(context(), strokeWidthDp()), strokeColor());
    return frame;
  }
}
