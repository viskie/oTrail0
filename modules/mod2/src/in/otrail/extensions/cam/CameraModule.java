package in.otrail.extensions.cam;

import in.otrail.extensions.cls.NormalizedButton;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.util.*;
import android.view.*;
import android.widget.*;
import in.otrail.modules.ModuleV1;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Separately downloaded Camera2 UI. No external camera app, native library or SDK dependency. */
public final class CameraModule implements ModuleV1 {
  private Activity a;private Host host;private LinearLayout root,controls;private FrameLayout previewBox;private TextureView texture;private TextView status;private Button shutter;
  private CameraManager manager;private CameraDevice camera;private CameraCaptureSession session;private CaptureRequest.Builder repeating;private ImageReader reader;private CameraCharacteristics chars;
  private HandlerThread cameraThread;private Handler cameraHandler;private final Handler main=new Handler(Looper.getMainLooper());private final ExecutorService files=Executors.newSingleThreadExecutor();
  private boolean live,closed,capturing,opening,grid=true,manualSensor,manualFocus;private long generation;private JSONObject pending;
  private String cameraId="",page="camera",flash="Off",wb="Auto";private int exposure,iso=200,timerSeconds,quality=95;private long exposureNs=10000000;private float zoom=1,focus;
  private android.util.Size jpegSize,previewSize;private Surface previewSurface;private final ArrayList<String> ids=new ArrayList<>();
  private static final int CAMERA=820,FOLDER=821;
  @Override public String id(){return "mod2";}
  private SharedPreferences prefs(){return a.getSharedPreferences("mod2_cam",0);}
  private int dp(int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
  private TextView label(String text,int size){TextView t=new TextView(a);t.setText(text);t.setTextColor(0xff40e0d0);t.setTextSize(size);t.setPadding(dp(8),dp(5),dp(8),dp(5));return t;}
  private Button button(String text,Runnable action){Button b=new NormalizedButton(a);b.setText(text);in.otrail.AppStyle.button(b);b.setMinWidth(0);b.setPadding(dp(5),0,dp(5),0);b.setOnClickListener(v->action.run());return b;}
  private LinearLayout column(){LinearLayout l=new LinearLayout(a);l.setOrientation(1);return l;}
  private void buttons(LinearLayout parent,Button... buttons){LinearLayout row=null;int col=0;for(Button b:buttons){if(row==null||col==3){row=new LinearLayout(a);parent.addView(row,new LinearLayout.LayoutParams(-1,-2));col=0;}LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(48),1);p.setMargins(dp(3),dp(3),dp(3),dp(3));row.addView(b,p);col++;}if(row!=null)while(col++<3)row.addView(new View(a),new LinearLayout.LayoutParams(0,dp(48),1));}
  private void ui(Runnable r){main.post(()->{if(!closed&&!a.isDestroyed())r.run();});}
  private void message(String value){ui(()->status.setText(value));}
  private void fail(Throwable e){message(e.getMessage()==null?e.toString():e.getMessage());}
  private interface Work{void run()throws Exception;}
  private void work(Work work){files.execute(()->{try{work.run();}catch(Exception e){fail(e);}});}
  @Override public View create(Activity activity,Host h)throws Exception {
    a=activity;host=h;manager=(CameraManager)a.getSystemService(Context.CAMERA_SERVICE);cameraId=prefs().getString("camera","");page=a.getIntent().getStringExtra("page");if(page==null)page="camera";
    root=column();root.setBackgroundColor(Color.BLACK);root.setPadding(dp(5),dp(3),dp(5),dp(3));buildPage(page);return root;
  }
  private void buildPage(String target){
    closeCamera();page=target;root.removeAllViews();    buttons(root,button("← Map",()->a.finish()),button("Camera",()->buildPage("camera")),button("Photos / stop albums",()->buildPage("gallery")),button("Sync media",()->buildPage("sync")));

    status=label("CAM · Photos stay in your selected public folder",12);root.addView(status);
    if(target.equals("settings")){settings();return;}if(target.equals("gallery")){gallery();return;}if(target.equals("sync")){sync();return;}
    boolean landscape=a.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    LinearLayout area=new LinearLayout(a);area.setOrientation(landscape?0:1);root.addView(area,new LinearLayout.LayoutParams(-1,0,1));
    previewBox=new FrameLayout(a);texture=new TextureView(a);previewBox.addView(texture,new FrameLayout.LayoutParams(-1,-1));previewBox.addView(new Grid(a),new FrameLayout.LayoutParams(-1,-1));
    area.addView(previewBox,new LinearLayout.LayoutParams(landscape?0:-1,landscape?-1:0,landscape?2:3));
    ScrollView scroll=new ScrollView(a);controls=column();scroll.addView(controls);area.addView(scroll,new LinearLayout.LayoutParams(landscape?0:-1,landscape?-1:0,landscape?1:2));
    shutter=button("● Capture",this::shutter);buttons(controls,shutter,button("Switch lens",this::chooseCamera),button("Photo folder",()->buildPage("settings")));
    texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){public void onSurfaceTextureAvailable(SurfaceTexture s,int w,int h){openCamera();}public void onSurfaceTextureSizeChanged(SurfaceTexture s,int w,int h){transform();}public boolean onSurfaceTextureDestroyed(SurfaceTexture s){closeCamera();return true;}public void onSurfaceTextureUpdated(SurfaceTexture s){}});
    texture.setOnTouchListener((v,e)->{if(e.getAction()==android.view.MotionEvent.ACTION_UP){focusOnce();v.performClick();}return true;});
    if(texture.isAvailable())openCamera();
  }
  private void settings(){
    ScrollView scroll=new ScrollView(a);LinearLayout body=column();scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    body.addView(label("Photo storage",20));body.addView(label(prefs().getString("folder","").isEmpty()?"Downloads / oTraiL / Photos (on this phone)":prefs().getString("folder",""),13));
    buttons(body,button("Choose photo folder",()->a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION),FOLDER)),button("Use phone Downloads",()->{prefs().edit().remove("folder").apply();buildPage("settings");}),button("Rebuild photo index",()->{message("Reading photo sidecars…");work(()->message("Indexed "+PhotoFiles.scan(a,prefs().getString("folder",""),host)+" photos; existing rows retained"));}));
    body.addView(label("JPEGs contain GPS (with fix time/accuracy), UTC capture time and stop identity. A matching .jpg.json sidecar preserves the reverse lookup if the app is reinstalled. Choose the same folder and rebuild the index after restoring your trail logs. Changing folders keeps all previous photos and index entries.",13));
    body.addView(label("Stop association uses the logged stop at the capture time, within 150 m, with a GPS observation no older than 2 minutes. During travel or uncertain GPS, photos remain unassigned rather than inventing a stop. Old fixes are marked by their original fix time. No photos or location data are uploaded.",13));
    body.addView(label("A reinstall may require granting access to the folder again. Trail backups and original photos are separate: retain/copy this photo folder as well.",13));
  }
  private void sync(){
    ScrollView scroll=new ScrollView(a);LinearLayout body=column();scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    body.addView(label("Sync media",20));
    body.addView(label(prefs().getString("folder","").isEmpty()?"Downloads / oTraiL / Photos (on this phone)":prefs().getString("folder",""),13));
    buttons(body,button("Choose folder",()->a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION),FOLDER)),button("Use phone Downloads",()->{prefs().edit().remove("folder").apply();buildPage("sync");}),button("Sync now",()->{message("Syncing media…");work(()->message("Synced "+PhotoFiles.sync(a,prefs().getString("folder",""),host)+" media items; existing rows retained"));}));
    body.addView(label("Scans the selected folder for photos and videos, reads their capture time from EXIF/video metadata or file date, and associates them with the nearest recorded stop. Original files are not moved or deleted.",13));
  }
  private void gallery(){
    long stop=a.getIntent().getLongExtra("stop_id",-1);LinearLayout body=column();ScrollView scroll=new ScrollView(a);scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    body.addView(label(stop>0?"Photos · stop #"+stop:"All photos · newest first",18));buttons(body,button("All photos",()->{a.getIntent().removeExtra("stop_id");buildPage("gallery");}),button("Folder / recovery",()->buildPage("settings")));
    work(()->{JSONArray list=new JSONArray(host.photos(stop));ui(()->{if(list.length()==0)body.addView(label("No indexed photos here yet.",14));for(int i=0;i<list.length();i++)try{JSONObject p=list.getJSONObject(i);String title=p.getString("filename")+"\nStop: "+p.optString("stop_id","unassigned")+" · "+new java.util.Date(p.getLong("captured_ms"));Button b=button(title,()->viewPhoto(p));b.setTextSize(12);body.addView(b,new LinearLayout.LayoutParams(-1,-2));}catch(Exception e){fail(e);}});});
  }
  private void viewPhoto(JSONObject p){
    message("Loading photo…");work(()->{Uri uri=Uri.parse(p.getString("uri"));BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;try(InputStream in=a.getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,options);}options.inSampleSize=1;while(options.outWidth/options.inSampleSize>2048||options.outHeight/options.inSampleSize>2048)options.inSampleSize*=2;options.inJustDecodeBounds=false;Bitmap image;try(InputStream in=a.getContentResolver().openInputStream(uri)){image=BitmapFactory.decodeStream(in,null,options);}if(image==null)throw new IOException("Photo unavailable; reselect its folder and rebuild index");ui(()->{LinearLayout view=column();ImageView display=new ImageView(a);display.setImageBitmap(image);display.setAdjustViewBounds(true);view.addView(display,new LinearLayout.LayoutParams(-1,dp(260)));view.addView(label("Stop #"+p.optString("stop_id","unassigned")+" · "+p.optString("stop_uid","no stop")+"\n"+p.optString("latitude","GPS unavailable")+", "+p.optString("longitude","")+"\nCapture: "+new Date(p.optLong("captured_ms"))+"\nGPS fix: "+new Date(p.optLong("fix_ms"))+" · ±"+p.optString("accuracy_m","?")+" m",12));new AlertDialog.Builder(a).setTitle("CAM · Photo details").setView(view).setPositiveButton("Close",(d,w)->image.recycle()).show();message("Photo opened · reverse stop lookup shown");});});
  }
  private void chooseCamera(){try{ids.clear();ArrayList<String> labels=new ArrayList<>();for(String id:manager.getCameraIdList()){CameraCharacteristics c=manager.getCameraCharacteristics(id);Integer lens=c.get(CameraCharacteristics.LENS_FACING);ids.add(id);labels.add("Lens "+id+" · "+(lens!=null&&lens==CameraCharacteristics.LENS_FACING_FRONT?"Front":"Rear"));}new AlertDialog.Builder(a).setTitle("Available cameras").setItems(labels.toArray(new String[0]),(d,i)->{cameraId=ids.get(i);prefs().edit().putString("camera",cameraId).apply();manualSensor=false;manualFocus=false;zoom=1;buildPage("camera");}).setNegativeButton("Cancel",null).show();}catch(Exception e){fail(e);}}
  private void openCamera(){
    if(!live||closed||!page.equals("camera")||texture==null||!texture.isAvailable()||camera!=null||opening)return;
    if(a.checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){a.requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA);return;}
    try {
      String[] all=manager.getCameraIdList();if(all.length==0)throw new IOException("No camera available");if(!Arrays.asList(all).contains(cameraId))cameraId=all[0];chars=manager.getCameraCharacteristics(cameraId);
      android.hardware.camera2.params.StreamConfigurationMap map=chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);if(map==null)throw new IOException("Camera has no supported streams");
      android.util.Size[] sizes=map.getOutputSizes(android.graphics.ImageFormat.JPEG);if(sizes==null||sizes.length==0)throw new IOException("Camera does not support JPEG");
      jpegSize=sizes[0];long best=0;String preferred=prefs().getString("resolution."+cameraId,"");for(android.util.Size size:sizes){long pixels=(long)size.getWidth()*size.getHeight();if(pixels<=12000000&&pixels>best){best=pixels;jpegSize=size;}if(size.toString().equals(preferred)){jpegSize=size;break;}}
      previewSize=map.getOutputSizes(SurfaceTexture.class)[0];long previewBest=Long.MAX_VALUE;for(android.util.Size size:map.getOutputSizes(SurfaceTexture.class)){long pixels=(long)size.getWidth()*size.getHeight();if(size.getWidth()<=1920&&size.getHeight()<=1080&&pixels>=640*480&&pixels<previewBest){previewSize=size;previewBest=pixels;}}
      cameraThread=new HandlerThread("CAM-camera");cameraThread.start();cameraHandler=new Handler(cameraThread.getLooper());long token=++generation;opening=true;
      renderControls();manager.openCamera(cameraId,new CameraDevice.StateCallback(){public void onOpened(CameraDevice device){if(token!=generation||!live||closed){device.close();return;}opening=false;camera=device;createSession(token);}public void onDisconnected(CameraDevice device){device.close();if(token==generation){camera=null;opening=false;message("Camera disconnected; return to Camera to retry");}}public void onError(CameraDevice device,int error){device.close();if(token==generation){camera=null;opening=false;message("Camera error "+error+"; return to Camera to retry");}}},cameraHandler);
    }catch(Exception e){opening=false;fail(e);closeCamera();}
  }
  private void createSession(long token){try {
    SurfaceTexture surface=texture.getSurfaceTexture();if(surface==null)return;surface.setDefaultBufferSize(previewSize.getWidth(),previewSize.getHeight());previewSurface=new Surface(surface);reader=ImageReader.newInstance(jpegSize.getWidth(),jpegSize.getHeight(),ImageFormat.JPEG,2);
    reader.setOnImageAvailableListener(source->{try(Image image=source.acquireNextImage()){if(image==null)return;ByteBuffer buffer=image.getPlanes()[0].getBuffer();byte[] jpeg=new byte[buffer.remaining()];buffer.get(jpeg);JSONObject context=pending;String folder=prefs().getString("folder","");if(context==null){message("Capture metadata missing; retry");return;}pending=null;work(()->{try{JSONObject saved=PhotoFiles.save(a,folder,jpeg,context,host);message("Saved · "+saved.getString("filename"));}finally{capturing=false;ui(()->{if(shutter!=null)shutter.setEnabled(true);});}});}catch(Exception e){capturing=false;ui(()->{if(shutter!=null)shutter.setEnabled(true);});fail(e);}},cameraHandler);
    camera.createCaptureSession(Arrays.asList(previewSurface,reader.getSurface()),new CameraCaptureSession.StateCallback(){public void onConfigured(CameraCaptureSession s){if(token!=generation||camera==null){s.close();return;}session=s;try{repeating=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);repeating.addTarget(previewSurface);apply(repeating);session.setRepeatingRequest(repeating.build(),null,cameraHandler);ui(()->{transform();message("Ready · "+jpegSize+" · tap preview to focus");});}catch(Exception e){fail(e);}}public void onConfigureFailed(CameraCaptureSession s){message("Camera stream combination unsupported; choose another lens/resolution");}},cameraHandler);
  }catch(Exception e){fail(e);}}
  private void transform(){if(texture==null||previewSize==null)return;int w=texture.getWidth(),h=texture.getHeight();if(w==0||h==0)return;int rotation=a.getWindowManager().getDefaultDisplay().getRotation();Matrix m=new Matrix();RectF view=new RectF(0,0,w,h);if(rotation==Surface.ROTATION_90||rotation==Surface.ROTATION_270){RectF buffer=new RectF(0,0,previewSize.getHeight(),previewSize.getWidth());buffer.offset(view.centerX()-buffer.centerX(),view.centerY()-buffer.centerY());m.setRectToRect(view,buffer,Matrix.ScaleToFit.FILL);float scale=Math.max((float)h/previewSize.getHeight(),(float)w/previewSize.getWidth());m.postScale(scale,scale,view.centerX(),view.centerY());m.postRotate(90*(rotation-2),view.centerX(),view.centerY());}else if(rotation==Surface.ROTATION_180)m.postRotate(180,view.centerX(),view.centerY());texture.setTransform(m);}
  private void apply(CaptureRequest.Builder b){
    b.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);int af=CaptureRequest.CONTROL_AF_MODE_OFF;int[] afModes=chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);if(afModes!=null&&!manualFocus)for(int mode:afModes)if(mode==CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)af=mode;else if(af==CaptureRequest.CONTROL_AF_MODE_OFF&&mode==CaptureRequest.CONTROL_AF_MODE_AUTO)af=mode;b.set(CaptureRequest.CONTROL_AF_MODE,af);if(manualFocus)b.set(CaptureRequest.LENS_FOCUS_DISTANCE,focus);
    b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,exposure);b.set(CaptureRequest.CONTROL_AE_MODE,manualSensor?CaptureRequest.CONTROL_AE_MODE_OFF:flash.equals("Auto")?CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH:flash.equals("Flash")?CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH:CaptureRequest.CONTROL_AE_MODE_ON);
    b.set(CaptureRequest.FLASH_MODE,flash.equals("Torch")?CaptureRequest.FLASH_MODE_TORCH:CaptureRequest.FLASH_MODE_OFF);
    int white=wb.equals("Daylight")?CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT:wb.equals("Cloudy")?CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT:wb.equals("Incandescent")?CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT:CaptureRequest.CONTROL_AWB_MODE_AUTO;b.set(CaptureRequest.CONTROL_AWB_MODE,white);
    Range<Float> zoomRange=chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);if(zoomRange!=null)b.set(CaptureRequest.CONTROL_ZOOM_RATIO,Math.max(zoomRange.getLower(),Math.min(zoom,zoomRange.getUpper())));
    else{Rect sensor=chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);if(sensor!=null){int w=(int)(sensor.width()/zoom),h=(int)(sensor.height()/zoom);b.set(CaptureRequest.SCALER_CROP_REGION,new Rect(sensor.centerX()-w/2,sensor.centerY()-h/2,sensor.centerX()+w/2,sensor.centerY()+h/2));}}
    if(manualSensor){Range<Integer> sr=chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);Range<Long> er=chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);if(sr!=null)b.set(CaptureRequest.SENSOR_SENSITIVITY,Math.max(sr.getLower(),Math.min(iso,sr.getUpper())));if(er!=null)b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,Math.max(er.getLower(),Math.min(exposureNs,er.getUpper())));}
  }
  private void update(){Handler h=cameraHandler;if(h!=null)h.post(()->{try{if(session!=null&&repeating!=null){apply(repeating);session.setRepeatingRequest(repeating.build(),null,cameraHandler);}}catch(Exception e){fail(e);}});}
  private void focusOnce(){Handler h=cameraHandler;if(h!=null)h.post(()->{try{if(camera==null||session==null)return;CaptureRequest.Builder b=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);b.addTarget(previewSurface);apply(b);b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_AUTO);b.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_START);session.capture(b.build(),null,cameraHandler);}catch(Exception e){fail(e);}});}
  private void shutter(){if(capturing||camera==null||session==null){message("Camera is not ready");return;}capturing=true;shutter.setEnabled(false);if(timerSeconds>0)message("Capture in "+timerSeconds+" seconds…");long token=generation;main.postDelayed(()->{if(!live||token!=generation){capturing=false;if(shutter!=null)shutter.setEnabled(true);return;}try{long time=System.currentTimeMillis();JSONObject context=new JSONObject(host.photoContext(time));context.put("camera_id",cameraId).put("resolution",jpegSize.toString());pending=context;Handler h=cameraHandler;if(h==null)throw new IOException("Camera closed");h.post(()->capture(token));}catch(Exception e){capturing=false;shutter.setEnabled(true);fail(e);}},timerSeconds*1000L);}
  private void capture(long token){try{if(token!=generation||camera==null||session==null||reader==null)return;CaptureRequest.Builder b=camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);b.addTarget(reader.getSurface());apply(b);b.set(CaptureRequest.JPEG_QUALITY,(byte)quality);int rotation=a.getWindowManager().getDefaultDisplay().getRotation()*90;Integer orientation=chars.get(CameraCharacteristics.SENSOR_ORIENTATION),facing=chars.get(CameraCharacteristics.LENS_FACING);int sensor=orientation==null?90:orientation;b.set(CaptureRequest.JPEG_ORIENTATION,(sensor+(facing!=null&&facing==CameraCharacteristics.LENS_FACING_FRONT?rotation:-rotation)+360)%360);session.capture(b.build(),new CameraCaptureSession.CaptureCallback(){@Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest request,CaptureFailure failure){capturing=false;pending=null;ui(()->shutter.setEnabled(true));message("Photo capture failed: "+failure.getReason());}},cameraHandler);}catch(Exception e){capturing=false;pending=null;ui(()->shutter.setEnabled(true));fail(e);}}
  private interface Choice{void select(String value);}
  private void choices(String title,String[] values,Choice action){new AlertDialog.Builder(a).setTitle(title).setItems(values,(d,i)->action.select(values[i])).setNegativeButton("Cancel",null).show();}
  private interface Slider{void change(int value);}
  private void slider(String title,int max,int value,Slider change){TextView caption=label(title,12);controls.addView(caption);SeekBar bar=new SeekBar(a);bar.setMax(Math.max(1,max));bar.setProgress(Math.max(0,value));controls.addView(bar);bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int p,boolean user){if(user)change.change(p);}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});}
  private void renderControls(){if(controls==null)return;while(controls.getChildCount()>1)controls.removeViewAt(1);
    buttons(controls,button("Flash / light",()->choices("Flash / light",Boolean.TRUE.equals(chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))?new String[]{"Off","Auto","Flash","Torch"}:new String[]{"Off"},v->{flash=v;update();})),button("Timer",()->choices("Capture timer",new String[]{"0","3","10"},v->timerSeconds=Integer.parseInt(v))),button("Grid",()->{grid=!grid;previewBox.invalidate();for(int i=0;i<previewBox.getChildCount();i++)previewBox.getChildAt(i).invalidate();}));
    buttons(controls,button("Resolution",()->{try{android.util.Size[] sizes=chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP).getOutputSizes(ImageFormat.JPEG);String[] names=new String[sizes.length];for(int i=0;i<names.length;i++)names[i]=sizes[i].toString();choices("JPEG resolution",names,v->{prefs().edit().putString("resolution."+cameraId,v).apply();buildPage("camera");});}catch(Exception e){fail(e);}}),button("White balance",()->{int[] modes=chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);ArrayList<String> supported=new ArrayList<>();if(modes!=null)for(int mode:modes){if(mode==CaptureRequest.CONTROL_AWB_MODE_AUTO)supported.add("Auto");if(mode==CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT)supported.add("Daylight");if(mode==CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT)supported.add("Cloudy");if(mode==CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT)supported.add("Incandescent");}choices("White balance",supported.toArray(new String[0]),v->{wb=v;update();});}),button("JPEG quality",()->choices("JPEG quality",new String[]{"85","95","100"},v->quality=Integer.parseInt(v))));
    Range<Float> zr=chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);Float maximum=chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);float maxZoom=zr!=null?zr.getUpper():maximum==null?1:maximum;slider("Zoom · 1–"+String.format(Locale.US,"%.1f×",maxZoom),100,(int)((zoom-1)/Math.max(.01f,maxZoom-1)*100),v->{zoom=1+(maxZoom-1)*v/100;update();});
    Range<Integer> ev=chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);if(ev!=null&&ev.getUpper()>ev.getLower()){exposure=Math.max(ev.getLower(),Math.min(exposure,ev.getUpper()));slider("Exposure compensation",ev.getUpper()-ev.getLower(),exposure-ev.getLower(),v->{exposure=ev.getLower()+v;update();});}
    Float minFocus=chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);if(minFocus!=null&&minFocus>0){buttons(controls,button("Focus: auto / manual",()->{manualFocus=!manualFocus;message(manualFocus?"Manual focus enabled":"Continuous autofocus enabled");update();}));slider("Manual focus · infinity → near",100,(int)(focus/minFocus*100),v->{focus=minFocus*v/100;manualFocus=true;update();});}
    int[] capabilities=chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);boolean manual=false;if(capabilities!=null)for(int cap:capabilities)if(cap==CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)manual=true;
    if(manual){buttons(controls,button("Sensor: auto / manual",()->{manualSensor=!manualSensor;message(manualSensor?"Manual ISO/exposure enabled":"Auto exposure enabled");update();}));Range<Integer> sensitivity=chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);if(sensitivity!=null)slider("Manual ISO · "+sensitivity.getLower()+"–"+sensitivity.getUpper(),100,20,v->{iso=sensitivity.getLower()+(sensitivity.getUpper()-sensitivity.getLower())*v/100;manualSensor=true;update();});Range<Long> exposureRange=chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);if(exposureRange!=null){long high=Math.min(exposureRange.getUpper(),1000000000L);slider("Manual shutter · logarithmic, up to "+high/1000000+" ms",100,50,v->{exposureNs=(long)(exposureRange.getLower()*Math.pow((double)high/exposureRange.getLower(),v/100.0));manualSensor=true;update();});}}
    controls.addView(label("Controls depend on the selected lens. Capture uses the latest logged GPS and the active logged stop. Camera permission is requested only when opened.",12));
  }
  private void closeCamera(){generation++;opening=false;capturing=false;pending=null;if(session!=null){session.close();session=null;}if(camera!=null){camera.close();camera=null;}if(reader!=null){reader.close();reader=null;}if(previewSurface!=null){previewSurface.release();previewSurface=null;}repeating=null;if(cameraThread!=null){cameraThread.quitSafely();cameraThread=null;}cameraHandler=null;}
  @Override public void resume(){live=true;if(page.equals("camera"))openCamera();}
  @Override public void pause(){live=false;closeCamera();}
  @Override public void close(){closed=true;live=false;closeCamera();files.shutdown();main.removeCallbacksAndMessages(null);}
  @Override public void permissionResult(int request,String[] permissions,int[] grants){if(request==CAMERA){if(grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)openCamera();else message("Camera permission denied. Photos and settings remain available; allow Camera in Android app settings to capture.");}}
  @Override public void activityResult(int request,int result,Intent intent){if(request==FOLDER&&result==Activity.RESULT_OK&&intent!=null&&intent.getData()!=null){try{Uri uri=intent.getData();a.getContentResolver().takePersistableUriPermission(uri,intent.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION));prefs().edit().putString("folder",uri.toString()).apply();buildPage("settings");}catch(Exception e){fail(e);}}}
  private final class Grid extends View {private final Paint paint=new Paint();Grid(Context c){super(c);setClickable(false);paint.setColor(0x88ffffff);paint.setStrokeWidth(dp(1));}protected void onDraw(Canvas c){if(!grid)return;for(int i=1;i<=2;i++){c.drawLine(getWidth()*i/3f,0,getWidth()*i/3f,getHeight(),paint);c.drawLine(0,getHeight()*i/3f,getWidth(),getHeight()*i/3f,paint);}}}
}
