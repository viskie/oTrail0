package in.otrail;

import android.content.Context;
import android.view.View;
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
}
