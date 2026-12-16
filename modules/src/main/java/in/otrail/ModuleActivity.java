package in.otrail;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.View;
import android.widget.Button;
import in.otrail.extensions.cls.NormalizedButton;
import android.widget.LinearLayout;
import android.widget.Toast;
import in.otrail.modules.ModuleV1;
import java.io.*;

public final class ModuleActivity extends Activity implements ModuleV1.Host {
  private final ExtensionsSwipe extensionsSwipe = new ExtensionsSwipe();
  @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
    return extensionsSwipe.dispatch(this, event, super::dispatchTouchEvent);
  }

  @Override public boolean dispatchKeyEvent(android.view.KeyEvent event){
    return extensionsSwipe.shortcut(this,event,ActionShortcuts.shellActive(this)) || super.dispatchKeyEvent(event);
  }
  private static ModuleV1 retainedModule;
  private static String retainedId="",retainedVersion="";
  private ModuleV1 module;private ModuleStore store;private SignedModuleCatalog.Release release;
  private LinearLayout floatingBack,floatingActions;private Button floatingToggle;private boolean floatingExpanded;
  private android.widget.FrameLayout.LayoutParams floatingParams;
  @Override public void onCreate(Bundle state){super.onCreate(state);store=new ModuleStore(this);
    try{
      String id=getIntent().getStringExtra("id"),version=store.active(id);
      for(SignedModuleCatalog.Release r:store.catalog(false))if(r.id().equals(id)&&r.version().equals(version))release=r;
      if ("mod13".equals(id) && getIntent().getBooleanExtra("quickNote",false) && release==null) {
        for(SignedModuleCatalog.Release r:store.catalog(false))
          if(id.equals(r.id()) && store.installed(r)){release=r;break;}
      }
      if(release==null)throw new IOException("Activate a module version first");
      log("open", "version " + release.version());
      if(retainedModule!=null&&id.equals(retainedId)&&version.equals(retainedVersion)){
        module=retainedModule;retainedModule=null;log("reuse", "retained module instance");
      }else{
        releaseRetained(id);module=store.load(release);
      }
      boolean sharedStyle = ModuleAppearance.applies(id);
      if (sharedStyle) setTheme(R.style.ModuleTheme);
      View view=module.create(this,this);
      ActionShortcuts.markModule(view,id);setContentView(view);
      if (sharedStyle) ModuleAppearance.attach(view,ModuleAppearance.purpleModule(id));
      log("create.complete", "");
      if(getParent()==null)addFloatingBack();
    }catch(Exception|LinkageError e){failed(e);}
  }
  private void failed(Throwable e){
    log("failure", e.getClass().getSimpleName() + ": " + e.getMessage());
    CrashReports.save(this,"Downloaded module",e);Toast.makeText(this,"Module stopped: "+e.getMessage(),Toast.LENGTH_LONG).show();
    if(release!=null && getParent()==null && !getIntent().getBooleanExtra("quickNote",false)){try{store.rollback(release.id());}catch(Exception ignored){store.deactivate(release.id());}}finish();
  }
  private void photoAccess(){if(release==null||!release.id().equals("mod2"))throw new SecurityException("CAM photo capability required");}
  @Override public String photoContext(long time)throws Exception{photoAccess();try(TrailDb db=new TrailDb(this)){return PhotoIndex.context(db,time).toString();}}
  @Override public void savePhoto(String json)throws Exception{photoAccess();try(TrailDb db=new TrailDb(this)){PhotoIndex.save(db,json);}}
  @Override public String photos(long stop)throws Exception{photoAccess();try(TrailDb db=new TrailDb(this)){return PhotoIndex.list(db,stop);}}
  @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);log("permission.result","request "+request);if(module!=null)try{module.permissionResult(request,permissions,grants);}catch(RuntimeException e){failed(e);}}
  @Override public File packageFile(){return store.file(release);}
  @Override public File privateDirectory(){File f=new File(getFilesDir(),"modules/data/"+release.id());f.mkdirs();return f;}
  @Override public String taskStatus(){return ModuleTaskService.readStatus(this,release.id());}
  @Override public String toolchains(boolean refresh)throws Exception{return store.toolchains(refresh);}
  @Override public String selectedToolchain()throws Exception{return store.selectedToolchain(release.id()).toString();}
  @Override public void selectToolchain(String id)throws Exception{
    org.json.JSONArray list=new org.json.JSONArray(store.toolchains(false));boolean found=false;for(int i=0;i<list.length();i++)if(list.getJSONObject(i).getString("id").equals(id))found=true;
    if(!found)throw new IOException("Toolchain is not in the verified catalog");
    android.util.AtomicFile atomic=new android.util.AtomicFile(new File(privateDirectory(),"selected-toolchain"));FileOutputStream out=atomic.startWrite();try{out.write(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));atomic.finishWrite(out);}catch(Exception e){atomic.failWrite(out);throw e;}
  }
  @Override public void cancelTask(){log("task.cancel","");startService(new Intent(this,ModuleTaskService.class).setAction("cancel"));}
  @Override public void startTask(String request) throws Exception {
    String action="";
    try{action=new org.json.JSONObject(request).optString("action","");}catch(Exception ignored){}
    log("task.request", action.isEmpty()?"request "+request.length()+" chars":"action "+action+" · "+request.length()+" chars");
    startTask(release.id(),release.version(),request);
  }
  @Override public File moduleDirectory(String id) throws Exception {
    String safe=moduleId(id);
    File directory=new File(getFilesDir(),"modules/data/"+safe);
    directory.mkdirs();
    return directory;
  }
  @Override public String moduleVersion(String id) throws Exception {
    return store.active(moduleId(id));
  }
  @Override public void startModuleTask(String id,String request) throws Exception {
    String safe=moduleId(id);
    String version=store.active(safe);
    if(version.isBlank())throw new IOException("Activate "+safe+" before starting its task");
    startTask(safe,version,request);
  }
  private void startTask(String id,String version,String request) throws Exception {
    if(request.length()>500000)throw new IOException("Module task too large");
    ModuleLog.event(id,"task.start","version "+version);
    startForegroundService(new Intent(this,ModuleTaskService.class)
        .putExtra("id",id)
        .putExtra("version",version)
        .putExtra("request",request));
  }
  @Override public String moduleTaskStatus(String id) throws Exception {
    return ModuleTaskService.readStatus(this,moduleId(id));
  }
  private static String moduleId(String id) throws IOException {
    if(id==null||!id.matches("[a-z][a-z0-9-]{0,63}"))throw new IOException("Invalid module ID");
    return id;
  }
  @Override public void installBuiltApk(File file) throws Exception {log("apk.install",file==null?"":file.getName());AppUpdater.prepareBuiltApk(this,file);AppUpdater.install(this,new File(getFilesDir(),"updates/verified.apk"));}
  @Override public void log(String event,String detail){ModuleLog.event(release==null?"module-host":release.id(),event,detail);}
  @Override public String logs(int limit){return ModuleLog.readJson(limit);}
  @Override public String crashLog(){return CrashReports.read(this);}
  @Override public void clearLogs(){ModuleLog.clear();}
  @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);log("activity.result","request "+request+" result "+result);if(module!=null)try{module.activityResult(request,result,data);}catch(RuntimeException e){failed(e);}}
  @Override protected void onResume(){super.onResume();log("resume","");if(module!=null)try{module.resume();}catch(RuntimeException e){failed(e);}}
  @Override protected void onPause(){log("pause","");if(module!=null)try{module.pause();}catch(RuntimeException e){CrashReports.save(this,"Module pause",e);}super.onPause();}
  boolean consumeModuleBack(){return module!=null&&module.backPressed();}
  @Override public void onBackPressed(){ if(extensionsSwipe.dismiss())return;if(floatingExpanded){collapseFloatingActions();return;}if(consumeModuleBack())return;super.onBackPressed();}
  @Override protected void onDestroy(){
    log("close","");
    if(module!=null){
      if(release!=null&&"mod3".equals(release.id())){
        try{module.detach();retainedModule=module;retainedId=release.id();retainedVersion=release.version();}
        catch(RuntimeException e){CrashReports.save(this,"Module detach",e);}
      }else try{module.close();}catch(RuntimeException e){CrashReports.save(this,"Module close",e);}
      module=null;
    }
    removeFloatingBack();super.onDestroy();
  }
  static void releaseRetained(String id){
    if(retainedModule==null||!id.equals(retainedId))return;
    try{retainedModule.close();}catch(RuntimeException ignored){}
    retainedModule=null;retainedId="";retainedVersion="";
  }
  @Override public void keepProcessAlive(boolean active){
    if(active)ModuleSessionService.start(this);else ModuleSessionService.stop(this);
  }
  @Override public View keyboard(android.content.Context context,in.otrail.modules.KeyboardV1.Target target)throws Exception{
    return KeyboardHost.embedded(context,target);
  }
  /** One floating button replaces the separate back and note icons. It reveals both plus the
   *  extensions drawer, which some modules cannot reach with the left-swipe gesture. */
  private void addFloatingBack(){
    View decor=getWindow().getDecorView();
    if(!(decor instanceof android.view.ViewGroup))return;
    if(floatingBack!=null)return;
    floatingBack=new LinearLayout(this);
    floatingBack.setClickable(false);
    floatingBack.setFocusable(false);
    floatingBack.setOrientation(LinearLayout.HORIZONTAL);
    floatingBack.setGravity(android.view.Gravity.CENTER_VERTICAL);
    floatingBack.setTag(R.id.preserve_overlay_shape, Boolean.TRUE);
    floatingToggle=fabButton("⋯",true);
    floatingToggle.setContentDescription("Module actions");
    floatingActions=new LinearLayout(this);
    floatingActions.setOrientation(LinearLayout.HORIZONTAL);
    floatingActions.setGravity(android.view.Gravity.CENTER_VERTICAL);
    Button back=fabButton("←",false);
    back.setContentDescription("Back");
    back.setOnClickListener(v->{collapseFloatingActions();onBackPressed();});
    Button note=fabButton("✎",false);
    note.setContentDescription("Quick note");
    note.setOnClickListener(v->{collapseFloatingActions();NotesOverlay.open(this);});
    Button home=fabButton("⌂",false);
    home.setContentDescription("Back to map");
    home.setOnClickListener(v->{
      collapseFloatingActions();
      Intent map=new Intent(this,MainActivity.class);
      map.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
      startActivity(map);
      finish();
    });
    Button extensions=fabButton("☰",false);
    extensions.setContentDescription("Open extensions panel");
    extensions.setOnClickListener(v->{collapseFloatingActions();extensionsSwipe.open(this);});
    floatingActions.addView(back,fabParams(32));
    floatingActions.addView(note,fabParams(32));
    floatingActions.addView(home,fabParams(32));
    floatingActions.addView(extensions,fabParams(32));
    floatingActions.setVisibility(View.GONE);
    floatingToggle.setClickable(true);
    floatingToggle.setOnClickListener(v->{try{if(floatingExpanded)collapseFloatingActions();else expandFloatingActions();}catch(Throwable error){android.util.Log.e("oTrail","floating actions failed",error);}});
    floatingBack.addView(floatingToggle,fabParams(34));
    floatingBack.addView(floatingActions);
    floatingParams=
        new android.widget.FrameLayout.LayoutParams(-2,-2,android.view.Gravity.TOP|android.view.Gravity.START);
    restoreFloatingPosition(decor);
    ((android.view.ViewGroup)decor).addView(floatingBack,floatingParams);
    installFloatingDrag(decor);
  }

  /** Restore the last floating position, like the old draggable pencil. */
  private void restoreFloatingPosition(View decor){
    android.content.SharedPreferences prefs=getSharedPreferences("module-overlay",MODE_PRIVATE);
    float x=prefs.getFloat("x",0f),y=prefs.getFloat("y",0.5f);
    int width=decor.getWidth(),height=decor.getHeight();
    if(width<=0||height<=0){
      android.util.DisplayMetrics metrics=getResources().getDisplayMetrics();
      width=metrics.widthPixels;height=metrics.heightPixels;
    }
    int size=dp(34);
    int availableWidth=Math.max(0,width-size),availableHeight=Math.max(0,height-size);
    floatingParams.leftMargin=Math.max(0,Math.min(availableWidth,Math.round(x*availableWidth)));
    floatingParams.topMargin=Math.max(0,Math.min(availableHeight,Math.round(y*availableHeight)));
  }

  /** Drag the circular ... button anywhere on screen; a tap still opens the actions. */
  private void installFloatingDrag(View decor){
    final float[] down=new float[2];
    final int[] start=new int[2];
    final boolean[] moved={false};
    final int slop=android.view.ViewConfiguration.get(this).getScaledTouchSlop();
    floatingToggle.setOnTouchListener((view,event)->{
      switch(event.getActionMasked()){
        case android.view.MotionEvent.ACTION_DOWN:
          down[0]=event.getRawX();down[1]=event.getRawY();
          start[0]=floatingParams.leftMargin;start[1]=floatingParams.topMargin;
          moved[0]=false;view.setPressed(true);
          return true;
        case android.view.MotionEvent.ACTION_MOVE:
          float dx=event.getRawX()-down[0],dy=event.getRawY()-down[1];
          if(!moved[0]&&Math.hypot(dx,dy)>slop)moved[0]=true;
          if(!moved[0])return true;
          int size=dp(34);
          int availableWidth=Math.max(0,decor.getWidth()-size);
          int availableHeight=Math.max(0,decor.getHeight()-size);
          floatingParams.leftMargin=Math.max(0,Math.min(availableWidth,start[0]+Math.round(dx)));
          floatingParams.topMargin=Math.max(0,Math.min(availableHeight,start[1]+Math.round(dy)));
          floatingBack.setLayoutParams(floatingParams);
          return true;
        case android.view.MotionEvent.ACTION_UP:
          view.setPressed(false);
          if(!moved[0])view.performClick();
          else saveFloatingPosition(decor);
          return true;
        case android.view.MotionEvent.ACTION_CANCEL:
          view.setPressed(false);
          return true;
        default:return true;
      }
    });
  }

  private void saveFloatingPosition(View decor){
    int size=dp(34);
    int availableWidth=Math.max(1,decor.getWidth()-size);
    int availableHeight=Math.max(1,decor.getHeight()-size);
    getSharedPreferences("module-overlay",MODE_PRIVATE).edit()
        .putFloat("x",Math.max(0f,Math.min(1f,floatingParams.leftMargin/(float)availableWidth)))
        .putFloat("y",Math.max(0f,Math.min(1f,floatingParams.topMargin/(float)availableHeight)))
        .apply();
  }
  private void expandFloatingActions(){
    if(floatingActions==null)return;
    floatingExpanded=true;
    floatingActions.getChildAt(1).setVisibility(NotesOverlay.available(this)?View.VISIBLE:View.GONE);
    floatingActions.setVisibility(View.VISIBLE);
  }
  private void collapseFloatingActions(){
    floatingExpanded=false;
    if(floatingActions!=null)floatingActions.setVisibility(View.GONE);
  }
  private Button fabButton(String text,final boolean primary){
    NormalizedButton button=new NormalizedButton(this) {
      @Override protected int backgroundColor(){return 0xeb102126;}
      @Override protected int strokeColor(){return primary?0xff42e2da:0xff2f9d99;}
      @Override protected int strokeWidthDp(){return primary?2:1;}
      @Override protected int textColor(){return 0xff80fff4;}
      @Override protected float textSizeSp(){return primary?13:12;}
      @Override protected float elevationDp(){return 6;}
      @Override protected android.graphics.drawable.Drawable background(boolean oval,boolean ripple){
        return ovalFrame();
      }
    };
    button.setText(text);
    button.setTag(R.id.preserve_overlay_shape,Boolean.TRUE);
    button.applyStyle(in.otrail.UiConfig.STYLE_BUTTON_FAB);
    return button;
  }
  private LinearLayout.LayoutParams fabParams(int size){
    LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(size),dp(size));
    params.setMargins(dp(4),0,dp(4),0);
    return params;
  }
  private void removeFloatingBack(){
    if(floatingBack==null)return;
    View parent=(View)floatingBack.getParent();
    if(parent instanceof android.view.ViewGroup)((android.view.ViewGroup)parent).removeView(floatingBack);
    floatingBack=null;floatingActions=null;floatingToggle=null;floatingParams=null;floatingExpanded=false;
  }
  private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
  @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus); if(focus)extensionsSwipe.installEdge(this);if(focus){getWindow().setDecorFitsSystemWindows(false);android.view.WindowInsetsController controller=getWindow().getDecorView().getWindowInsetsController();if(controller!=null){controller.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);controller.hide(android.view.WindowInsets.Type.systemBars());}}}

}
