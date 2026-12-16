package in.otrail;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.EditText;
import in.otrail.modules.KeyboardState;
import in.otrail.modules.KeyboardV1;
import in.otrail.modules.ModuleV1;
import java.io.IOException;

/** Host-side loader for the optional keyboard module. */
final class KeyboardHost {
  static final String ID="mod14";
  private KeyboardHost(){}

  static KeyboardV1 load(Context context)throws Exception{
    ModuleStore store=new ModuleStore(context);
    String version=store.active(ID);
    if(version.isBlank() && store.explicitlyDisabled(ID))throw new IOException("Activate the KB module first");
    for(SignedModuleCatalog.Release release:store.catalog(false)){
      if(!ID.equals(release.id())||(version.isBlank() ? !store.installed(release) : !version.equals(release.version())))continue;
      ModuleV1 module=store.load(release);
      if(!(module instanceof KeyboardV1 keyboard)){
        try{module.close();}catch(RuntimeException ignored){}
        throw new IOException("The active KB module has no keyboard API");
      }
      return keyboard;
    }
    throw new IOException("The active KB module version is not in the verified catalog");
  }

  static View create(Context context,KeyboardV1.Target target)throws Exception{
    KeyboardV1 keyboard=load(context);
    View view=keyboard.createKeyboard(context,target);
    if(view==null){
      keyboard.close();
      throw new IOException("The KB module returned no keyboard");
    }
    // A shell or IME may detach and reuse this exact view. Its key listeners
    // own the keyboard instance for the lifetime of the view.
    view.setTag(R.id.shortcut_exempt, true);
    return view;
  }

  /** A shell can attach this slot before or after an external keyboard connects. */
  static View embedded(Context context, KeyboardV1.Target target) {
    class Slot extends android.widget.FrameLayout implements android.hardware.input.InputManager.InputDeviceListener {
      final android.hardware.input.InputManager manager = context.getSystemService(android.hardware.input.InputManager.class);
      Slot(){super(context);setTag(R.id.shortcut_exempt,true);}
      void refresh(){
        if(KeyboardState.hardwareKeyboard(context)){setVisibility(GONE);return;}
        if(getChildCount()==0){
          try {addView(create(context,target));}
          catch(Exception | LinkageError unavailable){
            android.util.Log.w("oTraiL-KB","Embedded keyboard unavailable",unavailable);
            setVisibility(GONE);return;
          }
        }
        setVisibility(VISIBLE);
      }
      @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        if(manager!=null)manager.registerInputDeviceListener(this,new android.os.Handler(android.os.Looper.getMainLooper()));
        refresh();
      }
      @Override protected void onDetachedFromWindow(){
        if(manager!=null)manager.unregisterInputDeviceListener(this);
        super.onDetachedFromWindow();
      }
      public void onInputDeviceAdded(int id){refresh();}
      public void onInputDeviceRemoved(int id){refresh();}
      public void onInputDeviceChanged(int id){refresh();}
    }
    return new Slot();
  }

  /**
   * Embed the active KB module keyboard below an EditText, disabling the system soft keyboard.
   * Returns the keyboard view on success, or null if the KB module is unavailable.
   */
  static View attach(Activity activity, EditText field) {
    return attach(activity, field, null);
  }

  /**
   * Embed the active KB module keyboard at the bottom of the screen (not inline), disabling the
   * stock soft keyboard. The app content above shrinks to make room. Pass a container to anchor
   * inside it; otherwise the activity's content view is used.
   */
  static View attach(Activity activity, EditText field, android.view.ViewGroup container) {
    if (activity == null || field == null) return null;
    if (KeyboardState.hardwareKeyboard(activity)) {
      KeyboardState.metric(activity);
      field.setShowSoftInputOnFocus(false);
      android.view.inputmethod.InputMethodManager ime =
          activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
      if (ime != null) ime.hideSoftInputFromWindow(field.getWindowToken(), 0);
    }
    try {
      View keyboard = embedded(activity, new KeyboardV1.Target() {
        public void text(String value) {
          int a = Math.max(0, field.getSelectionStart());
          int b = Math.max(0, field.getSelectionEnd());
          field.getText().replace(Math.min(a, b), Math.max(a, b), value);
        }
        public void key(int code, int meta) {
          long now = android.os.SystemClock.uptimeMillis();
          for (int action : new int[] { android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP })
            field.dispatchKeyEvent(new android.view.KeyEvent(now, now, action, code, 0, meta));
        }
      });
      field.setShowSoftInputOnFocus(false);
      android.view.ViewGroup host = container != null ? container
          : (android.view.ViewGroup) activity.findViewById(android.R.id.content);
      if (host != null && keyboard.getParent() == null) {
        android.view.ViewGroup.LayoutParams params;
        if (host instanceof android.widget.FrameLayout) {
          params = new android.widget.FrameLayout.LayoutParams(
              android.view.ViewGroup.LayoutParams.MATCH_PARENT,
              android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
              android.view.Gravity.BOTTOM);
        } else {
          params = new android.view.ViewGroup.LayoutParams(
              android.view.ViewGroup.LayoutParams.MATCH_PARENT,
              android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        host.addView(keyboard, params);
        if (host instanceof android.widget.FrameLayout && host.getChildCount() >= 2) {
          View content = host.getChildAt(0);
          int original = content.getPaddingBottom();
          host.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            int inset = keyboard.isShown() ? keyboard.getHeight() : 0;
            if (content.getPaddingBottom()!=original+inset)
              content.setPadding(content.getPaddingLeft(),content.getPaddingTop(),content.getPaddingRight(),original+inset);
          });
        }
      }
      return keyboard;
    } catch (Exception | LinkageError unavailable) {
      android.util.Log.d("KeyboardHost", "KB module unavailable", unavailable);
      return null;
    }
  }
}
