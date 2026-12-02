package in.otrail;

import android.app.*;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Host-owned shortcut. File markers keep visibility in sync across the app and modules processes. */
final class NotesOverlay implements Application.ActivityLifecycleCallbacks {
  private static final String TAG="otrail.quick.notes";
  private static String scope(Activity a){
    if(a instanceof ModuleActivity)return a.getIntent().getStringExtra("id");
    if(a instanceof MainActivity)return ((MainActivity)a).notesScope();
    if(a instanceof ModuleWorkspaceActivity)return ((ModuleWorkspaceActivity)a).notesScope();
    return a.getClass().getSimpleName();
  }
  private static File hidden(Activity a,String key){
    return new File(a.getFilesDir(),"modules/notes-hidden/"+key);
  }
  static void refresh(Activity a){
    if(a.getParent()!=null||a.isFinishing()||a.isDestroyed())return;
    FrameLayout decor=(FrameLayout)a.getWindow().getDecorView();
    View existing=decor.findViewWithTag(TAG);
    String key=scope(a);
    File packages=new File(a.getFilesDir(),"modules/packages/mod13");
    File[] versions=packages.listFiles();
    boolean installed=false;
    if(versions!=null)for(File version:versions)
      if(new File(version,"module.oTrail0").isFile()){installed=true;break;}
    if(!installed||key==null||hidden(a,key).exists()){
      if(existing!=null)decor.removeView(existing);
      return;
    }
    if(existing!=null)return;
    Button note=new Button(a);
    note.setTag(TAG); note.setText("✎");note.setTextSize(22);note.setPadding(0,0,0,0);
    note.setContentDescription("Quick note. Hold to configure visibility.");
    android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
    bg.setColor(0xeb102126);bg.setCornerRadius(100);bg.setStroke(2,0xff42e2da);
    note.setBackgroundTintList(null);note.setBackground(bg);note.setTextColor(0xff80fff4);
    note.setOnClickListener(v->a.startActivity(new Intent(a,ModuleActivity.class)
        .putExtra("id","mod13").putExtra("quickNote",true)));
    note.setOnLongClickListener(v->{settings(a);return true;});
    int size=Math.round(44*a.getResources().getDisplayMetrics().density);
    decor.addView(note,new FrameLayout.LayoutParams(size,size,Gravity.END|Gravity.CENTER_VERTICAL));
  }
  static void settings(Activity a){
    LinkedHashMap<String,String> options=new LinkedHashMap<>();
    options.put("map","Map");options.put("downloads","Map downloads");
    options.put("ModuleManagerActivity","Extension modules");options.put("RemoteDesktopActivity","Remote desktop");
    try{
      ModuleStore store=new ModuleStore(a);
      for(SignedModuleCatalog.Release r:store.catalog(false))
        if(store.installed(r))options.putIfAbsent(r.id(),r.name());
    }catch(Exception e){ModuleLog.event("host","notes.settings",e.toString());}
    String[] keys=options.keySet().toArray(new String[0]);
    boolean[] visible=new boolean[keys.length];
    for(int i=0;i<keys.length;i++)visible[i]=!hidden(a,keys[i]).exists();
    new AlertDialog.Builder(a).setTitle("Show floating notes icon")
        .setMultiChoiceItems(options.values().toArray(new String[0]),visible,(d,i,on)->{
          File f=hidden(a,keys[i]);
          try{
            if(on){if(f.exists()&&!f.delete())throw new IOException("Cannot restore shortcut");}
            else{f.getParentFile().mkdirs();f.createNewFile();}
            refresh(a);
          }catch(IOException e){Toast.makeText(a,e.getMessage(),Toast.LENGTH_SHORT).show();}
        }).setPositiveButton("Done",null).show();
  }
  public void onActivityResumed(Activity a){refresh(a);}
  public void onActivityCreated(Activity a,Bundle state){}
  public void onActivityStarted(Activity a){}
  public void onActivityPaused(Activity a){}
  public void onActivityStopped(Activity a){}
  public void onActivityDestroyed(Activity a){}
  public void onActivitySaveInstanceState(Activity a,Bundle state){}
}
