package in.otrail;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.EditText;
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
    return view;
  }

  /**
   * Embed the active KB module keyboard below an EditText, disabling the system soft keyboard.
   * Returns the keyboard view on success, or null if the KB module is unavailable.
   */
  static View attach(Activity activity, EditText field) {
    if (activity == null || field == null) return null;
    try {
      View keyboard = create(activity, new KeyboardV1.Target() {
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
      return keyboard;
    } catch (Exception | LinkageError unavailable) {
      android.util.Log.d("KeyboardHost", "KB module unavailable", unavailable);
      return null;
    }
  }
}
