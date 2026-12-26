package in.otrail.extensions.files;

import in.otrail.extensions.cls.NormalizedButton;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.jcraft.jsch.ChannelSftp;
import in.otrail.modules.ModuleV1;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * File manager for the installed Debian root filesystem and phone storage.
 * The Debian image is browsed directly on disk; phone storage needs All files access.
 */
public final class FileManagerModule implements ModuleV1 {
  private static final int BG = 0xff0b0e13, SURFACE = 0xff12161d, SURFACE_ALT = 0xff171c24,
      TEXT = 0xfff8fafc, MUTED = 0xff8494a3, CYAN = 0xff00d4ff, PURPLE = 0xff9b59ff,
      GREEN = 0xff55ff55, RED = 0xffff3838, BORDER = 0xff2a3555;

  private final java.util.concurrent.ExecutorService remoteWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
  private final Map<String,org.json.JSONObject> remoteProfiles = new java.util.LinkedHashMap<>();
  private RemoteFolders remotes;
  private int listing;
  private volatile int searchGeneration;
  private EditText searchField;
  private boolean resettingSearch;
  private Runnable scheduledSearch;
  private final java.util.concurrent.ExecutorService searches = java.util.concurrent.Executors.newSingleThreadExecutor();

  private String remoteBase,remotePath,downloadPath;
  private org.json.JSONObject downloadProfile;
  private static final int SFTP_SAVE = 8741;
  private String pickMode;
  private boolean projectPicker;
  private EditText saveName;
  private View saveThere;
  private Activity activity;
  private Host host;
  private FrameLayout container;
  private LinearLayout listScreen, viewerScreen, pdfScreen, rootChips, entriesList, actionsRow;
  private TextView status, pathText, viewerTitle, viewerBody, pdfTitle, pdfPageLabel;
  private ImageView pdfImage;
  private PdfRenderer pdfRenderer;
  private ParcelFileDescriptor pdfDescriptor;
  private int pdfPage, pdfPageCount;
  private float pdfZoom = 1f;
  private String rootKey = "debian";
  /** First removable volume exposed by Android, when the device has an SD card. */
  private File sdCardRoot;
  private File current;
  private final Map<String, File> lastPaths = new HashMap<>();
  private File clipSource;
  private boolean clipMove;
  private String remoteClipPath,remoteClipName,remoteClipRoot;
  private boolean remoteClipDirectory;
  private boolean loading;
  private List<File> entries = new ArrayList<>();
  private Button pasteButton, grantButton;
  private View addButton;
  private String downloadKind = "sftp";
  private final List<String> driveIds = new ArrayList<>();
  private final List<String> driveNames = new ArrayList<>();
  private final Handler main = new Handler(Looper.getMainLooper());

  @Override public String id() {
    return "mod8";
  }

  @Override public View create(Activity activity, Host host) throws Exception {
    this.activity = activity;
    this.host = host;
    pickMode=activity.getIntent().getStringExtra("tpPicker");
    projectPicker="project".equals(pickMode);
    remotes = new RemoteFolders(activity);
    sdCardRoot = findSdCardRoot();
    for(String id:remotes.prefs.getAll().keySet()) {
      try {remoteProfiles.put(id,remotes.read(id));}
      catch(Exception e){logError("remote-profile-unreadable",e);}
    }
    container = new FrameLayout(activity);
    container.setBackgroundColor(BG);
    listScreen = buildListScreen();
    viewerScreen = buildViewerScreen();
    pdfScreen = buildPdfScreen();
    container.addView(listScreen, new FrameLayout.LayoutParams(-1, -1));
    container.addView(viewerScreen, new FrameLayout.LayoutParams(-1, -1));
    container.addView(pdfScreen, new FrameLayout.LayoutParams(-1, -1));
    addButton = buildAddButton();
    FrameLayout.LayoutParams addParams = new FrameLayout.LayoutParams(dp(46), dp(46),
        Gravity.BOTTOM | Gravity.END);
    addParams.setMargins(0, 0, dp(14), dp(14));
    container.addView(addButton, addParams);
    show(listScreen);
    if (!root("debian").isDirectory() && root("phone").isDirectory()) rootKey = "phone";
    rebuildRoots();
    open(root(rootKey));
    return container;
  }

  // ------------------------------------------------------------------ list screen

  private LinearLayout buildListScreen() {
    LinearLayout root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(9), dp(7), dp(9), dp(7));

    LinearLayout header = new LinearLayout(activity);
    header.setGravity(Gravity.CENTER_VERTICAL);
    String pickTitle = projectPicker ? "PROJECT FOLDER" : pickMode==null?"FILE MANAGER":("save".equals(pickMode)?"SAVE IN FILES":"OPEN FROM FILES");
    TextView title = label(pickTitle, 17, TEXT);
    title.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
    header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    header.addView(chip("↑ UP", this::goUp), new LinearLayout.LayoutParams(dp(58), dp(30)));
    root.addView(header);
    if(projectPicker){
      root.addView(chip("Use This Folder",this::pickProject),new LinearLayout.LayoutParams(-1,dp(32)));
    }
    if("terminal".equals(pickMode)){
      root.addView(chip("Use current folder",()->{
        if(current==null || rootKey.startsWith("sftp-")){setStatus("Choose a local folder or import a remote file",RED);return;}
        pick(Uri.fromFile(current),true);
      }));
    }
    if("save".equals(pickMode)){
      LinearLayout filename=new LinearLayout(activity);
      saveName=field("");saveName.setSingleLine(true);
      saveName.setShowSoftInputOnFocus(activity.getResources().getConfiguration().orientation!=android.content.res.Configuration.ORIENTATION_LANDSCAPE);saveName.setHint("Filename");
      saveName.setText(activity.getIntent().getStringExtra("filename"));
      filename.addView(saveName,new LinearLayout.LayoutParams(0,-2,1));
      saveThere=chip("SAVE HERE",this::pickName);filename.addView(saveThere);
      root.addView(filename);
    }

    HorizontalScrollView rootScroll = new HorizontalScrollView(activity);
    rootScroll.setHorizontalScrollBarEnabled(false);
    rootChips = new LinearLayout(activity);
    rootChips.setOrientation(LinearLayout.HORIZONTAL);
    rootScroll.addView(rootChips, new HorizontalScrollView.LayoutParams(-2, -2));
    root.addView(rootScroll);

    HorizontalScrollView pathScroll = new HorizontalScrollView(activity);
    pathScroll.setHorizontalScrollBarEnabled(false);
    pathText = label("", 10, CYAN);
    pathText.setTypeface(Typeface.MONOSPACE);
    pathText.setSingleLine(true);
    pathText.setPadding(dp(4), dp(6), dp(4), dp(6));
    pathScroll.addView(pathText, new HorizontalScrollView.LayoutParams(-2, -2));
    root.addView(pathScroll);

    searchField = field("");
    searchField.setSingleLine(true);
    if(pickMode!=null)searchField.setShowSoftInputOnFocus(activity.getResources().getConfiguration().orientation!=android.content.res.Configuration.ORIENTATION_LANDSCAPE);
    searchField.setHint("Search files and folders, including subfolders");
    searchField.setContentDescription("Search names in this folder and subfolders");
    searchField.addTextChangedListener(new android.text.TextWatcher(){
      public void beforeTextChanged(CharSequence s,int start,int count,int after){}
      public void onTextChanged(CharSequence s,int start,int before,int count){if(!resettingSearch)searchChanged();}
      public void afterTextChanged(android.text.Editable s){}
    });
    root.addView(searchField,new LinearLayout.LayoutParams(-1,dp(42)));
    actionsRow = new LinearLayout(activity);
    actionsRow.setGravity(Gravity.CENTER_VERTICAL);
    actionsRow.addView(chip("NEW FOLDER", this::newFolder), new LinearLayout.LayoutParams(0, dp(30), 1));
    pasteButton = chip("PASTE", this::paste);
    pasteButton.setVisibility(View.GONE);
    actionsRow.addView(pasteButton, new LinearLayout.LayoutParams(0, dp(30), 1));
    actionsRow.addView(chip("GO TO…", this::jumpToPath), new LinearLayout.LayoutParams(0, dp(30), 1));
    grantButton = chip("ALLOW ALL FILES", this::requestAllFiles);
    grantButton.setVisibility(View.GONE);
    actionsRow.addView(grantButton, new LinearLayout.LayoutParams(0, dp(30), 1));
    root.addView(actionsRow);

    status = label("", 10, MUTED);
    status.setPadding(dp(3), dp(4), dp(3), dp(4));
    root.addView(status);

    ScrollView scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    entriesList = new LinearLayout(activity);
    entriesList.setOrientation(LinearLayout.VERTICAL);
    entriesList.setPadding(0, 0, 0, dp(58));
    scroll.addView(entriesList, new ScrollView.LayoutParams(-1, -2));
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    return root;
  }

  private void configureRemote() {
    LinearLayout form = new LinearLayout(activity);
    form.setOrientation(LinearLayout.VERTICAL);
    form.setPadding(dp(14), 0, dp(14), 0);
    EditText server = field(""), port = field("22"), user = field(""), password = field(""), folder = field(".");
    server.setHint("SSH host"); user.setHint("Username"); password.setHint("Password");
    folder.setHint("Starting folder"); port.setHint("Port"); port.setInputType(InputType.TYPE_CLASS_NUMBER);
    password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    for (EditText item : new EditText[]{server,port,user,password,folder}) { item.setSingleLine(true); form.addView(item); }
    ScrollView scroller = new ScrollView(activity); scroller.addView(form);
    AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Add SFTP folder").setView(scroller)
        .setNegativeButton("Cancel",null).setPositiveButton("Connect",null).create();
    dialog.setOnShowListener(event -> dialog.getButton(-1).setOnClickListener(v -> {
      try {
        int number = Integer.parseInt(port.getText().toString());
        String address = server.getText().toString().trim(), account = user.getText().toString().trim();
        if (number < 1 || number > 65535 || address.isEmpty() || account.isEmpty())
          throw new IllegalArgumentException("Enter a host, port (1–65535), and username");
        String path = folder.getText().toString().trim();
        org.json.JSONObject profile = new org.json.JSONObject().put("host",address).put("port",number)
            .put("user",account).put("password",password.getText().toString()).put("folder",path.isEmpty()?".":path);
        String id = "sftp-" + java.util.UUID.randomUUID();
        dialog.dismiss();
        selectRemote(id,profile);
      } catch(Exception e) { server.setError(e.getMessage()); }
    }));
    dialog.show();
  }

  private void selectRemote(String id, org.json.JSONObject profile) {
    rootKey = id; current = null;
    remoteBase = null;
    rebuildRoots();
    listRemote(profile,profile.optString("folder"));
  }

  private void selectDrive(String id, org.json.JSONObject profile) {
    rootKey = id;
    current = null;
    remoteBase = null;
    driveIds.clear();
    driveNames.clear();
    driveIds.add("root");
    driveNames.add("My Drive");
    rebuildRoots();
    listCurrentDrive(profile);
  }

  private void listCurrentDrive(org.json.JSONObject profile) {
    if(saveThere!=null)saveThere.setEnabled(false);
    resetSearch();
    final int ticket = ++listing;
    final String folderId = driveIds.get(driveIds.size() - 1);
    actionsRow.setVisibility(View.GONE);
    entriesList.removeAllViews();
    searchField.setEnabled(false);
    pathText.setText(profile.optString("account") + " · " + TextUtils.join(" / ", driveNames));
    setStatus("Loading Google Drive…", MUTED);
    remoteWorker.execute(() -> {
      List<GoogleDrive.Entry> rows = null;
      String failure = null;
      try {
        rows = GoogleDrive.list(profile, folderId);
      } catch (Exception error) {
        failure = error.getMessage();
      }
      final List<GoogleDrive.Entry> listed = rows;
      final String problem = failure;
      main.post(() -> {
        if (activity == null || ticket != listing) return;
        if (problem != null) {
          logError("drive-list-failed", new Exception(problem));
          setStatus(problem, RED);
          entriesList.addView(chip("RETRY", () -> listCurrentDrive(profile)));
          return;
        }
        for (GoogleDrive.Entry entry : listed) entriesList.addView(driveRow(profile, entry));
        if (listed.isEmpty()) entriesList.addView(note("This folder is empty."));
        setStatus(listed.size() + " entr" + (listed.size() == 1 ? "y" : "ies")
            + (projectPicker ? " · Tap a folder to browse" : " · Tap a file to save a copy"), MUTED);
      });
    });
  }

  private View driveRow(org.json.JSONObject profile, GoogleDrive.Entry entry) {
    String detail = entry.directory ? "Folder"
        : entry.googleDocument ? "Google document" : FileOps.size(entry.bytes);
    detail += " · " + FileOps.date(entry.modified);
    return entryRow(entry.name, entry.directory, detail, () -> {
      if (entry.directory) {
        driveIds.add(entry.id);
        driveNames.add(entry.name);
        listCurrentDrive(profile);
      } else if (projectPicker) {
        setStatus("Choose a folder, not a file.", CYAN);
      } else {
        chooseDriveDownload(profile, entry);
      }
    }, null);
  }

  private void chooseDriveDownload(org.json.JSONObject profile, GoogleDrive.Entry entry) {
    if (entry.googleDocument) {
      setStatus("Google documents must be exported from Drive in a browser.", RED);
      return;
    }
    downloadProfile = profile;
    downloadPath = entry.id;
    downloadKind = "drive";
    activity.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
        .putExtra(Intent.EXTRA_TITLE, entry.name), SFTP_SAVE);
  }

  private void listRemote(org.json.JSONObject profile, String path) {
    if(saveThere!=null)saveThere.setEnabled(false);
    resetSearch();
    final int ticket = ++listing;
    final String id = rootKey;
    actionsRow.setVisibility(View.VISIBLE);
    grantButton.setVisibility(View.GONE);
    entriesList.removeAllViews();
    pathText.setText(profile.optString("user")+"@"+profile.optString("host")+" · "+path);
    setStatus("Connecting…", MUTED);
    remoteWorker.execute(() -> {
      try {
        RemoteFolders.connect(profile, channel -> {
          String real = channel.realpath(path);
          List<FolderSearch.Entry> rows=FolderSearch.remote(channel,real);
          rows.sort((a,b)->{
            int type=Boolean.compare(b.directory,a.directory);
            return type==0?a.name.compareToIgnoreCase(b.name):type;
          });
          main.post(() -> {
            if (activity == null || ticket != listing) return;
            try { if (!remoteProfiles.containsKey(id)) { remotes.save(id,profile); remoteProfiles.put(id,profile); } }
            catch(Exception e) { setStatus("Could not save folder: "+e.getMessage(),RED); return; }
            if (remoteBase == null) remoteBase = real;
            if(saveThere!=null)saveThere.setEnabled(true);
            remotePath = real; rebuildRoots();
            pathText.setText(profile.optString("user")+"@"+profile.optString("host")+" · "+real);
            searchField.setEnabled(true);
            for(FolderSearch.Entry entry:rows)entriesList.addView(remoteRow(profile,entry,""));
            if(rows.isEmpty())entriesList.addView(note("This folder is empty."));
            setStatus(rows.size()+(pickMode==null?" entries · Tap a file to save a copy":" entries"),MUTED);
          });
        });
      } catch(RemoteFolders.UnknownKey first) {
        main.post(() -> {
          if (activity == null || ticket != listing) return;
          new AlertDialog.Builder(activity).setTitle("Trust SSH host key?")
              .setMessage(profile.optString("host")+" · "+profile.optInt("port")+"\n"+first.fingerprint)
              .setNegativeButton("Cancel",(d,w)->setStatus("Connection cancelled",MUTED))
              .setPositiveButton("Trust and connect",(d,w)->{
                try {profile.put("pin",first.key);listRemote(profile,path);}
                catch(Exception e){setStatus(e.getMessage(),RED);}
              }).show();
        });
      } catch(Exception e) {
        main.post(() -> { if(activity!=null && ticket==listing) {
          setStatus("SFTP: "+e.getMessage(),RED);
          entriesList.addView(chip("Retry",()->listRemote(profile,path)));
        }});
      }
    });
  }

  private void chooseDownload(org.json.JSONObject profile,String path,String name) {
    if(projectPicker){setStatus("Choose a folder, not a file.",CYAN);return;}
    if(pickMode!=null){pick(EditorStorage.remote(rootKey,path),true);return;}
    downloadProfile=profile; downloadPath=path; downloadKind="sftp";
    activity.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
        .putExtra(Intent.EXTRA_TITLE,name),SFTP_SAVE);
  }

  @Override public void activityResult(int request,int result,Intent data) {
    if(request!=SFTP_SAVE) return;
    org.json.JSONObject profile=downloadProfile;
    String path=downloadPath;
    final boolean drive="drive".equals(downloadKind);
    downloadProfile=null; downloadPath=null; downloadKind="sftp";
    if(result!=Activity.RESULT_OK || data==null || data.getData()==null || profile==null)return;
    android.content.ContentResolver resolver=activity.getContentResolver();
    Uri target=data.getData();
    setStatus("Downloading…",MUTED);
    remoteWorker.execute(()->{
      try {
        if(drive){
          try(java.io.OutputStream out=resolver.openOutputStream(target,"wt")){
            if(out==null)throw new java.io.IOException("Cannot open destination");
            GoogleDrive.download(profile,path,out);
          }
        } else RemoteFolders.connect(profile,channel->{
          try(java.io.OutputStream out=resolver.openOutputStream(target,"wt")){
            if(out==null)throw new java.io.IOException("Cannot open destination");
            channel.get(RemoteFolders.literal(path),out);
          }
        });
        main.post(()->{if(activity!=null)setStatus("Download complete",GREEN);});
      }catch(Exception e){main.post(()->{if(activity!=null)setStatus("Download incomplete: "+e.getMessage(),RED);});}
    });
  }

  private void rebuildRoots() {
    rootChips.removeAllViews();
    rootChips.addView(rootChip("DEBIAN", "debian"));
    rootChips.addView(rootChip("PHONE", "phone"));
    if (sdCardRoot != null && sdCardRoot.isDirectory() && sdCardRoot.canRead())
      rootChips.addView(rootChip("SD CARD", "sdcard"));
    rootChips.addView(rootChip("APP DATA", "app"));
    for(Map.Entry<String,org.json.JSONObject> item:remoteProfiles.entrySet()){
      org.json.JSONObject profile=item.getValue();
      final boolean drive="google".equals(profile.optString("type"));
      if(pickMode!=null && drive && !projectPicker)continue;
      final String title=drive?profile.optString("account")+" · Google Drive"
          :profile.optString("user")+"@"+profile.optString("host")+":"+profile.optString("folder");
      View source=rootChip(title,item.getKey());
      source.setOnClickListener(v->{
        if(drive)selectDrive(item.getKey(),profile);else selectRemote(item.getKey(),profile);
      });
      source.setOnLongClickListener(v->{
        new AlertDialog.Builder(activity)
            .setTitle(drive?"Forget Google Drive account?":"Forget SFTP folder?").setMessage(title)
            .setNegativeButton("Cancel",null).setPositiveButton("Forget",(d,w)->{
              remotes.prefs.edit().remove(item.getKey()).apply(); remoteProfiles.remove(item.getKey());
              if(rootKey.equals(item.getKey())) {rootKey="app"; open(root(rootKey));}
              rebuildRoots();
            }).show();return true;
      });
      rootChips.addView(source);
    }
  }

  /** Floating add button; it stays on the right edge as saved locations accumulate. */
  private View buildAddButton() {
    TextView button = new TextView(activity);
    button.setText("+");
    button.setTextSize(22);
    button.setTypeface(Typeface.DEFAULT_BOLD);
    button.setGravity(Gravity.CENTER);
    button.setTextColor(0xff000000);
    button.setContentDescription("Add a storage location");
    button.setElevation(dp(8));
    GradientDrawable frame = new GradientDrawable();
    frame.setShape(GradientDrawable.OVAL);
    frame.setColor(CYAN);
    frame.setStroke(dp(1), 0xff000000);
    button.setBackground(frame);
    button.setOnClickListener(v -> {if(pickMode!=null && !projectPicker)configureRemote();else addLocation();});
    return button;
  }

  private void addLocation() {
    String[] options = {"SFTP folder", "Google Drive account"};
    new AlertDialog.Builder(activity).setTitle("Add location")
        .setItems(options, (dialog, index) -> {
          if (index == 0) configureRemote();
          else configureDrive();
        })
        .setNegativeButton("CANCEL", null)
        .show();
  }

  private void configureDrive() {
    LinearLayout form = new LinearLayout(activity);
    form.setOrientation(LinearLayout.VERTICAL);
    form.setPadding(dp(14), 0, dp(14), 0);
    TextView help = label("Create an OAuth client of type Desktop app in Google Cloud Console,"
        + " enable the Google Drive API, and paste its client ID and secret. Sign-in continues in"
        + " your browser; each account you add becomes its own tab.", 10, MUTED);
    help.setPadding(0, dp(6), 0, dp(8));
    EditText clientId = field(""), clientSecret = field("");
    clientId.setHint("OAuth client ID");
    clientSecret.setHint("OAuth client secret");
    form.addView(help);
    form.addView(clientId);
    form.addView(clientSecret);
    ScrollView scroller = new ScrollView(activity);
    scroller.addView(form);
    AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Connect Google Drive")
        .setView(scroller).setNegativeButton("Cancel", null)
        .setPositiveButton("Sign in", null).create();
    dialog.setOnShowListener(event -> dialog.getButton(-1).setOnClickListener(v -> {
      String id = clientId.getText().toString().trim();
      String secret = clientSecret.getText().toString().trim();
      if (id.isEmpty() || secret.isEmpty()) {
        clientId.setError("Enter the OAuth client ID and secret");
        return;
      }
      dialog.dismiss();
      signInDrive(id, secret);
    }));
    dialog.show();
  }

  private void signInDrive(String clientId, String clientSecret) {
    final Activity owner = activity;
    setStatus("Waiting for Google sign-in in the browser…", CYAN);
    new Thread(() -> {
      try {
        final org.json.JSONObject profile = GoogleDrive.authorize(owner, clientId, clientSecret);
        final String id = "gdrive-" + java.util.UUID.randomUUID();
        main.post(() -> {
          if (activity == null) return;
          try {
            remotes.save(id, profile);
            remoteProfiles.put(id, profile);
          } catch (Exception error) {
            logError("save-drive-failed", error);
            setStatus("Could not save the account: " + error.getMessage(), RED);
            return;
          }
          selectDrive(id, profile);
        });
      } catch (Exception error) {
        logError("drive-sign-in-failed", error);
        main.post(() -> {
          if (activity != null) setStatus("Google sign-in failed: " + error.getMessage(), RED);
        });
      }
    }, "files-drive-signin").start();
  }

  private View rootChip(String text, String key) {
    boolean active = key.equals(rootKey);
    TextView chip = new TextView(activity);
    chip.setText(text);
    chip.setTextSize(10);
    chip.setTypeface(Typeface.DEFAULT_BOLD);
    chip.setGravity(Gravity.CENTER);
    chip.setPadding(dp(12), dp(6), dp(12), dp(6));
    chip.setTextColor(active ? 0xff000000 : CYAN);
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(active ? CYAN : SURFACE_ALT);
    frame.setCornerRadius(dp(14));
    frame.setStroke(dp(1), active ? CYAN : BORDER);
    chip.setBackground(frame);
    chip.setOnClickListener(v -> {
      rootKey = key;
      rebuildRoots();
      File directory = lastPaths.get(key);
      open(directory != null && directory.isDirectory() ? directory : root(key));
    });
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
    p.setMargins(dp(2), dp(3), dp(3), dp(3));
    chip.setLayoutParams(p);
    return chip;
  }

  private void goUp() {
    if(rootKey.startsWith("gdrive-")){
      org.json.JSONObject profile=remoteProfiles.get(rootKey);
      if(profile==null)return;
      if(driveIds.size()>1){
        driveIds.remove(driveIds.size()-1);
        driveNames.remove(driveNames.size()-1);
        listCurrentDrive(profile);
      } else setStatus("Already at the top of Google Drive.",MUTED);
      return;
    }
    if(rootKey.startsWith("sftp-")){
      if(remoteBase!=null && remotePath!=null && !remotePath.equals(remoteBase)){
        int slash=remotePath.lastIndexOf('/');
        listRemote(remoteProfiles.get(rootKey),slash<=0?"/":remotePath.substring(0,slash));
      }
      return;
    }
    File parent = current == null ? null : current.getParentFile();
    if (parent == null) {
      setStatus("Already at the top of this volume.", MUTED);
      return;
    }
    open(parent);
  }

  private void open(File directory) {
    if(saveThere!=null)saveThere.setEnabled(false);
    resetSearch();
    final int ticket = ++listing;
    actionsRow.setVisibility(View.VISIBLE);
    if (directory == null) return;
    if (isPhonePath(directory) && needsAllFiles()) {
      current = directory;
      lastPaths.put(rootKey, directory);
      renderList(new ArrayList<>(), directory);
      new android.app.AlertDialog.Builder(activity).setTitle("Allow access to phone files?")
          .setMessage("Enable All files access in Android settings to browse this folder.")
          .setNegativeButton("Cancel", null)
          .setPositiveButton("Settings", (dialog, which) -> requestAllFiles()).show();
      return;
    }
    if (!directory.exists()) {
      current = directory;
      lastPaths.put(rootKey, directory);
      renderList(new ArrayList<>(), directory);
      return;
    }
    if (!directory.isDirectory()) {
      setStatus("Not a folder: " + directory.getAbsolutePath(), RED);
      return;
    }
    if (!directory.canRead() && !isPhonePath(directory)) {
      setStatus("No read access to " + directory.getAbsolutePath(), RED);
      return;
    }
    loading = true;
    setStatus("Loading…", MUTED);
    new Thread(() -> {
      List<File> result = null;
      String failure = null;
      try {
        result = FileOps.list(directory);
      } catch (Exception error) {
        failure = error.getMessage();
      }
      final List<File> listed = result;
      final String problem = failure;
      main.post(() -> {
        loading = false;
        if (activity == null || ticket != listing) return;
        if (problem != null) {
          current = directory;
          lastPaths.put(rootKey, directory);
          logError("list-failed", new Exception(problem));
          setStatus(problem, RED);
          renderList(new ArrayList<>(), directory);
          return;
        }
        searchField.setEnabled(true);
        if(saveThere!=null)saveThere.setEnabled(true);
        entries = listed;
        current = directory;
        lastPaths.put(rootKey, directory);
        renderList(listed, directory);
      });
    }, "files-list").start();
  }

  private void renderList(List<File> files, File directory) {
    entriesList.removeAllViews();
    pathText.setText(directory.getAbsolutePath());
    grantButton.setVisibility(needsAllFiles() && isPhonePath(directory) ? View.VISIBLE : View.GONE);

    if ("debian".equals(rootKey) && !directory.exists()) {
      entriesList.addView(note("Debian is not installed yet. Activate GOD and finish the Debian "
          + "image setup, then open this module again.\n\nExpected: " + directory.getAbsolutePath()));
      setStatus("Debian root filesystem not found.", RED);
      return;
    }
    if (!directory.exists()) {
      entriesList.addView(note("This path does not exist: " + directory.getAbsolutePath()));
      setStatus("Path not found.", RED);
      return;
    }
    if (files.isEmpty()) {
      entriesList.addView(note("This folder is empty."));
    } else {
      for (File file : files) entriesList.addView(fileRow(file));
    }
    setStatus(files.size() + " item" + (files.size() == 1 ? "" : "s")
        + (clipSource != null ? " · clipboard: " + (clipMove ? "move " : "copy ")
            + clipSource.getName() : ""), MUTED);
  }

  private View remoteRow(org.json.JSONObject profile,FolderSearch.Entry entry,String relative) {
    String metadata=(entry.directory?"Folder":FileOps.size(entry.bytes))+" · "+FileOps.date(entry.modified);
    if(!relative.isEmpty())metadata=relative+" · "+metadata;
    return entryRow(entry.name,entry.directory,metadata,()->{
      if(entry.directory)listRemote(profile,entry.path);
      else chooseDownload(profile,entry.path,entry.name);
    },()->remoteActions(profile,entry));
  }

  private void remoteActions(org.json.JSONObject profile,FolderSearch.Entry entry) {
    List<String> labels = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();
    if (entry.directory) {
      labels.add("Open folder");
      actions.add(() -> listRemote(profile, entry.path));
    } else {
      labels.add("Download");
      actions.add(() -> chooseDownload(profile, entry.path, entry.name));
    }
    labels.add("Copy to clipboard");
    actions.add(() -> setRemoteClipboard(entry));
    new AlertDialog.Builder(activity)
        .setTitle(entry.name)
        .setItems(labels.toArray(new String[0]), (dialog, index) -> {
          try {
            actions.get(index).run();
          } catch (Exception error) {
            setStatus(String.valueOf(error.getMessage()), RED);
          }
        })
        .setNegativeButton("CANCEL", null)
        .show();
  }

  private void resetSearch(){
    searchGeneration++;
    if(scheduledSearch!=null)main.removeCallbacks(scheduledSearch);
    resettingSearch=true;
    searchField.setText("");
    searchField.setEnabled(false);
    resettingSearch=false;
  }

  private void searchChanged(){
    final int generation=++searchGeneration;
    if(scheduledSearch!=null)main.removeCallbacks(scheduledSearch);
    String query=searchField.getText().toString().trim();
    org.json.JSONObject profile=remoteProfiles.get(rootKey);
    String base=profile==null?(current==null?null:current.getAbsolutePath()):remotePath;
    if(base==null)return;
    if(query.isEmpty()){
      if(profile!=null)listRemote(profile,base);else renderList(entries,current);
      return;
    }
    entriesList.removeAllViews();
    setStatus("Searching subfolders…",CYAN);
    scheduledSearch=()->searches.execute(()->{
      if(generation!=searchGeneration)return;
      FolderSearch results=new FolderSearch();
      try{
        if(profile==null)results.run(base,query,FolderSearch::local,()->generation!=searchGeneration);
        else RemoteFolders.connect(profile,channel->results.run(base,query,
            path->FolderSearch.remote(channel,path),()->generation!=searchGeneration));
        main.post(()->{
          if(activity==null||generation!=searchGeneration)return;
          entriesList.removeAllViews();
          for(FolderSearch.Entry entry:results.matches){
            String relative=entry.path.substring(base.endsWith("/")?base.length():base.length()+1);
            if(profile!=null)entriesList.addView(remoteRow(profile,entry,relative));
            else{
              File file=new File(entry.path);
              entriesList.addView(entryRow(entry.name,entry.directory,relative,
                  ()->{if(entry.directory)open(file);else openFile(file);},()->actions(file)));
            }
          }
          if(results.matches.isEmpty())entriesList.addView(note("No matching files or folders."));
          setStatus((results.limited?"First 250 matches · refine search":results.matches.size()+" matches")
              +(results.skipped==0?"":" · "+results.skipped+" unreadable folders"),MUTED);
        });
      }catch(Exception error){main.post(()->{
        if(activity!=null&&generation==searchGeneration)setStatus("Search failed: "+error.getMessage(),RED);
      });}
    });
    main.postDelayed(scheduledSearch,250);
  }

  private View fileRow(File file) {
    boolean directory = file.isDirectory();
    String detail;
    if (directory) {
      long count = FileOps.countChildren(file);
      detail = count + " item" + (count == 1 ? "" : "s") + " · " + FileOps.date(file.lastModified());
    } else {
      detail = (isPdf(file) ? "pdf · " : FileOps.isText(file) ? "text · " : "")
          + FileOps.size(file.length()) + " · " + FileOps.date(file.lastModified());
    }
    return entryRow(file.getName(),directory,detail,()->{if(directory)open(file);else openFile(file);},()->actions(file));
  }

  private View entryRow(String title,boolean directory,String detail,Runnable openAction,Runnable menu) {
    LinearLayout row = new LinearLayout(activity);
    row.setOrientation(LinearLayout.VERTICAL);
    row.setPadding(dp(8), dp(6), dp(8), dp(6));
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(SURFACE);
    frame.setCornerRadius(dp(8));
    frame.setStroke(dp(1), directory ? BORDER : 0xff1b2430);
    row.setBackground(frame);

    LinearLayout top = new LinearLayout(activity);
    top.setGravity(Gravity.CENTER_VERTICAL);
    TextView badge = label(directory ? "DIR" : "FILE", 9, directory ? CYAN : PURPLE);
    badge.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
    badge.setPadding(0, 0, dp(6), 0);
    top.addView(badge);
    TextView name = label(title, 12, directory ? CYAN : TEXT);
    name.setSingleLine(true);
    name.setEllipsize(TextUtils.TruncateAt.END);
    if (directory) name.setTypeface(Typeface.DEFAULT_BOLD);
    top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
    TextView more = label("⋯", 15, MUTED);
    more.setPadding(dp(8), 0, dp(2), 0);
    if(menu!=null)top.addView(more);
    row.addView(top);

    row.addView(label(detail,9,MUTED));
    row.setOnClickListener(v->{try{openAction.run();}catch(Throwable error){logError("row-open-failed",error);setStatus(error.getMessage()==null?error.getClass().getSimpleName():error.getMessage(),RED);}});
    more.setOnClickListener(v->{if(menu==null)return;try{menu.run();}catch(Throwable error){logError("row-menu-failed",error);setStatus(error.getMessage()==null?error.getClass().getSimpleName():error.getMessage(),RED);}});
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.setMargins(0, dp(2), 0, dp(2));
    row.setLayoutParams(p);
    return row;
  }

  private void openFile(File file) {
    if(projectPicker){setStatus("Choose a folder, not a file.",CYAN);return;}
    if(pickMode!=null){pick(Uri.fromFile(file),true);return;}
    if (isPdf(file)) openPdf(file);
    else if (FileOps.isText(file)) viewText(file);
    else details(file);
  }

  private void pickProject(){
    try{
      org.json.JSONObject ref=new org.json.JSONObject().put("v",ProjectStorage.VERSION);
      String name;
      if(rootKey!=null && rootKey.startsWith("gdrive-")){
        if(!remoteProfiles.containsKey(rootKey))throw new IOException("This Google Drive account was removed. Pick another location.");
        if(driveIds.isEmpty())throw new IOException("Open a Google Drive folder first.");
        name=driveNames.isEmpty()?"Google Drive":driveNames.get(driveNames.size()-1);
        ref.put("backend","drive").put("profile",rootKey)
            .put("path",driveIds.get(driveIds.size()-1)).put("name",name);
      }else if(rootKey!=null && rootKey.startsWith("sftp-")){
        if(!remoteProfiles.containsKey(rootKey))throw new IOException("This SFTP location was removed. Pick another location.");
        if(remotePath==null||remotePath.isEmpty())throw new IOException("Open an SFTP folder first.");
        name=remotePath.length()>1?remotePath.substring(remotePath.lastIndexOf('/')+1):remotePath;
        if(name.isEmpty())name=remotePath;
        ref.put("backend","sftp").put("profile",rootKey).put("path",remotePath).put("name",name);
      }else{
        if(current==null||!current.isDirectory())throw new IOException("Open a folder first.");
        name=current.getName().isEmpty()?"Local":current.getName();
        ref.put("backend","local").put("rootKey",rootKey==null?"":rootKey)
            .put("path",current.getCanonicalPath()).put("name",name);
      }
      activity.setResult(Activity.RESULT_OK,new Intent().putExtra("tpProject",ref.toString()));
      activity.finish();
    }catch(Exception error){
      logError("project-pick-failed",error);
      setStatus(error.getMessage()==null?"Cannot use this folder":error.getMessage(),RED);
    }
  }

  private void pickName(){
    String name=saveName.getText().toString().trim();
    if(name.isEmpty()||name.equals(".")||name.equals("..")||name.contains("/")||name.indexOf(0)>=0){saveName.setError("Enter a filename");return;}
    if(rootKey.startsWith("sftp-")){
      if(remotePath==null)return;
      String path=(remotePath.endsWith("/")?remotePath:remotePath+"/")+name;
      Uri chosen=EditorStorage.remote(rootKey,path);
      final int ticket=listing;
      org.json.JSONObject profile=remoteProfiles.get(rootKey);
      remoteWorker.execute(()->{
        try{RemoteFolders.connect(profile,ch->{
          boolean exists=true;
          try{if(ch.stat(RemoteFolders.literal(path)).isDir())throw new java.io.IOException("Choose a file, not a directory");}
          catch(com.jcraft.jsch.SftpException e){if(e.id!=2)throw e;exists=false;}
          final boolean replace=exists;main.post(()->{if(activity!=null&&listing==ticket)pick(chosen,replace);});
        });}catch(Exception e){main.post(()->{if(activity!=null&&listing==ticket)setStatus(e.getMessage(),RED);});}
      });
    }else if(current!=null){
      File target=new File(current,name);
      if(target.isDirectory()){saveName.setError("Choose a file, not a directory");return;}
      pick(Uri.fromFile(target),target.exists());
    }
  }
  private void pick(Uri uri,boolean exists){
    if("terminal".equals(pickMode) && !"file".equals(uri.getScheme())){
      new AlertDialog.Builder(activity).setMessage("Import a private copy into the shell workspace?")
        .setNegativeButton("Cancel",null).setPositiveButton("Import",(dialog,w)->importForShell(uri)).show();return;
    }
    Runnable finish=()->{
      activity.setResult(Activity.RESULT_OK,new Intent().putExtra("tpFile",uri.toString()));
      activity.finish();
    };
    if("save".equals(pickMode)&&exists)new AlertDialog.Builder(activity).setTitle("Replace "+uri.getLastPathSegment()+"?")
        .setNegativeButton("Cancel",null).setPositiveButton("Replace",(d,w)->finish.run()).show();
    else finish.run();
  }
  private void importForShell(Uri uri){
    final Activity owner=activity;
    remoteWorker.execute(()->{
      File imported=null;
      try{
        File dir=new File(host.moduleDirectory("mod3"),"imports");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot create shell imports folder");
        String leaf=String.valueOf(uri.getLastPathSegment()).replaceAll("[^a-zA-Z0-9._-]","_");
        imported=File.createTempFile("import-","-"+leaf.substring(0,Math.min(80,leaf.length())),dir);
        final int limit=16*1024*1024;
        if(EditorStorage.remote(uri))java.nio.file.Files.write(imported.toPath(),EditorStorage.read(owner,uri,limit));
        else try(java.io.InputStream in=owner.getContentResolver().openInputStream(uri);
                 java.io.OutputStream out=new java.io.FileOutputStream(imported)){
          if(in==null)throw new IOException("URI unavailable");
          byte[] buf=new byte[16384];int n,total=0;
          while((n=in.read(buf))!=-1){if(n>limit-total)throw new IOException("Import exceeds 16 MiB");out.write(buf,0,n);total+=n;}
        }
        final File ready=imported;
        main.post(()->{if(activity==owner && !owner.isFinishing())pick(Uri.fromFile(ready),true);else ready.delete();});
      }catch(Exception e){if(imported!=null)imported.delete();main.post(()->{if(activity==owner)setStatus(e.toString(),RED);});}
    });
  }

  private static boolean isPdf(File file) {
    return file.isFile() && file.getName().toLowerCase(Locale.US).endsWith(".pdf");
  }

  private void actions(File file) {
    List<String> labels = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();
    if (file.isDirectory()) {
      labels.add("Open terminal here");
      actions.add(()->{
        try{
          if(host.moduleVersion("mod3").isEmpty())throw new IOException("Activate the shell manager");
          activity.startActivity(new Intent().setClassName(activity,"in.otrail.ModuleActivity")
            .putExtra("id","mod3").putExtra("deviceCwd",file.getCanonicalPath()));
        }catch(Exception e){setStatus(e.toString(),RED);}
      });
      labels.add("Open folder");
      actions.add(() -> open(file));
    } else if (isPdf(file)) {
      labels.add("View PDF");
      actions.add(() -> openPdf(file));
    } else if (FileOps.isText(file)) {
      labels.add("View text");
      actions.add(() -> viewText(file));
    }
    labels.add("Rename");
    actions.add(() -> rename(file));
    labels.add("Copy to clipboard");
    actions.add(() -> setClipboard(file, false));
    labels.add("Move to clipboard");
    actions.add(() -> setClipboard(file, true));
    labels.add("Details");
    actions.add(() -> details(file));
    labels.add("Delete");
    actions.add(() -> confirmDelete(file));
    new AlertDialog.Builder(activity)
        .setTitle(file.getName())
        .setItems(labels.toArray(new String[0]), (dialog, index) -> {
          try {
            actions.get(index).run();
          } catch (Exception error) {
            setStatus(String.valueOf(error.getMessage()), RED);
          }
        })
        .setNegativeButton("CANCEL", null)
        .show();
  }

  private void setClipboard(File file, boolean move) {
    clipSource = file;
    clipMove = move;
    remoteClipPath = null; remoteClipName = null; remoteClipRoot = null; remoteClipDirectory = false;
    showPasteButton(move ? "PASTE (MOVE)" : "PASTE (COPY)");
    setStatus((move ? "Move " : "Copied ") + file.getName()
        + " · open the destination folder, then PASTE.", CYAN);
  }

  private void setRemoteClipboard(FolderSearch.Entry entry) {
    remoteClipPath = entry.path;
    remoteClipName = entry.name;
    remoteClipRoot = rootKey;
    remoteClipDirectory = entry.directory;
    clipSource = null;
    clipMove = false;
    showPasteButton("PASTE (COPY)");
    setStatus("Copied " + entry.name + " · open the destination folder, then PASTE.", CYAN);
  }

  private void showPasteButton(String text) {
    pasteButton.setText(text);
    pasteButton.setVisibility(View.VISIBLE);
  }

  private void clearClipboard() {
    clipSource = null;
    clipMove = false;
    remoteClipPath = null; remoteClipName = null; remoteClipRoot = null; remoteClipDirectory = false;
    pasteButton.setVisibility(View.GONE);
  }

  private org.json.JSONObject remoteTargetProfile() {
    return rootKey != null && rootKey.startsWith("sftp-") ? remoteProfiles.get(rootKey) : null;
  }

  private void paste() {
    org.json.JSONObject targetProfile = remoteTargetProfile();
    if (remoteClipPath != null) {
      if (targetProfile == null && current == null) { setStatus("Open a destination folder first.", RED); return; }
      pasteRemote(targetProfile != null);
      return;
    }
    File source = clipSource;
    if (source == null) { setStatus("Nothing to paste.", MUTED); return; }
    if (targetProfile != null) {
      uploadToRemote(source, targetProfile);
      return;
    }
    File targetDirectory = current;
    if (targetDirectory == null) { setStatus("Open a destination folder first.", RED); return; }
    String sourcePath = source.getAbsolutePath();
    String targetPath = targetDirectory.getAbsolutePath();
    if (sourcePath.equals(targetPath) || targetPath.startsWith(sourcePath + File.separator)) {
      setStatus("A folder cannot be copied into itself.", RED);
      return;
    }
    final File destination = FileOps.uniqueTarget(targetDirectory, source.getName());
    final boolean move = clipMove;
    setStatus((move ? "Moving " : "Copying ") + source.getName() + "…", CYAN);
    new Thread(() -> {
      String failure = null;
      try {
        if (move) FileOps.move(source, destination);
        else FileOps.copy(source, destination);
      } catch (Exception error) {
        logError(move ? "move-failed" : "copy-failed", error);
        failure = "Failed: " + error.getMessage();
      }
      final String problem = failure;
      main.post(() -> {
        if (activity == null) return;
        if (problem != null) {
          setStatus(problem, RED);
          return;
        }
        clearClipboard();
        setStatus("Saved to " + destination.getAbsolutePath(), GREEN);
        open(current);
      });
    }, "files-paste").start();
  }

  /** Copies an SFTP entry into the open SFTP folder or downloads it to the open local folder. */
  private void pasteRemote(boolean remoteTarget) {
    final org.json.JSONObject profile = remoteProfiles.get(remoteClipRoot);
    final String sourcePath = remoteClipPath, sourceName = remoteClipName;
    final String targetPath = remoteTarget ? remotePath
        : (current == null ? null : current.getAbsolutePath());
    if (profile == null || sourcePath == null || targetPath == null) return;
    if (remoteTarget && remoteClipRoot != null && !remoteClipRoot.equals(rootKey)) {
      setStatus("Copy between different SFTP servers is not supported.", RED);
      return;
    }
    if (remoteTarget && (targetPath.equals(sourcePath) || targetPath.startsWith(sourcePath + "/"))) {
      setStatus("A folder cannot be copied into itself.", RED);
      return;
    }
    final boolean directory = remoteClipDirectory;
    setStatus("Copying " + sourceName + "…", CYAN);
    remoteWorker.execute(() -> {
      String failure = null;
      try {
        RemoteFolders.connect(profile, channel -> {
          if (remoteTarget) {
            String destination = uniqueRemote(channel, targetPath, sourceName);
            copyRemote(channel, sourcePath, destination);
          } else {
            copyRemoteToLocal(channel, sourcePath, new File(targetPath));
          }
        });
      } catch (Exception error) {
        logError(directory ? "remote-folder-copy-failed" : "remote-copy-failed", error);
        failure = error.getMessage();
      }
      final String problem = failure;
      main.post(() -> {
        if (activity == null) return;
        if (problem != null) {
          setStatus("Copy failed: " + problem, RED);
          return;
        }
        clearClipboard();
        setStatus("Copied to " + targetPath, GREEN);
        if (remoteTarget) listRemote(profile, targetPath); else open(current);
      });
    });
  }

  /** Uploads a local file or folder into the open SFTP folder. */
  private void uploadToRemote(File source, final org.json.JSONObject profile) {
    final String targetPath = remotePath;
    if (targetPath == null) return;
    setStatus("Uploading " + source.getName() + "…", CYAN);
    remoteWorker.execute(() -> {
      String failure = null;
      try {
        RemoteFolders.connect(profile, channel -> {
          String destination = uniqueRemote(channel, targetPath, source.getName());
          copyLocalToRemote(channel, source, destination);
        });
      } catch (Exception error) {
        logError("upload-failed", error);
        failure = error.getMessage();
      }
      final String problem = failure;
      main.post(() -> {
        if (activity == null) return;
        if (problem != null) {
          setStatus("Upload failed: " + problem, RED);
          return;
        }
        clearClipboard();
        setStatus("Uploaded to " + targetPath, GREEN);
        listRemote(profile, targetPath);
      });
    });
  }

  private static String joinRemote(String directory, String name) {
    return directory.endsWith("/") ? directory + name : directory + "/" + name;
  }

  private static String uniqueRemote(ChannelSftp channel, String directory, String name) throws Exception {
    java.util.Set<String> names = new java.util.HashSet<>();
    for (ChannelSftp.LsEntry entry : channel.ls(RemoteFolders.literal(directory))) names.add(entry.getFilename());
    if (!names.contains(name)) return joinRemote(directory, name);
    int dot = name.lastIndexOf('.');
    String base = dot > 0 ? name.substring(0, dot) : name;
    String extension = dot > 0 ? name.substring(dot) : "";
    for (int index = 2; ; index++) {
      String candidate = base + " (" + index + ")" + extension;
      if (!names.contains(candidate)) return joinRemote(directory, candidate);
    }
  }

  private void copyRemote(ChannelSftp channel, String source, String destination) throws Exception {
    com.jcraft.jsch.SftpATTRS attrs = channel.stat(RemoteFolders.literal(source));
    if (attrs.isDir()) {
      try { channel.mkdir(RemoteFolders.literal(destination)); } catch (Exception ignored) {}
      for (ChannelSftp.LsEntry child : channel.ls(RemoteFolders.literal(source))) {
        String name = child.getFilename();
        if (name.equals(".") || name.equals("..")) continue;
        copyRemote(channel, joinRemote(source, name), joinRemote(destination, name));
      }
      return;
    }
    File temp = File.createTempFile("otrail-copy", ".tmp", activity.getCacheDir());
    try {
      try (java.io.OutputStream out = new java.io.FileOutputStream(temp)) {
        channel.get(RemoteFolders.literal(source), out);
      }
      try (java.io.InputStream in = new java.io.FileInputStream(temp)) {
        channel.put(in, RemoteFolders.literal(destination));
      }
    } finally {
      if (!temp.delete()) temp.deleteOnExit();
    }
  }

  private void copyRemoteToLocal(ChannelSftp channel, String source, File targetDirectory) throws Exception {
    String name = source.substring(source.lastIndexOf('/') + 1);
    File destination = FileOps.uniqueTarget(targetDirectory, name);
    com.jcraft.jsch.SftpATTRS attrs = channel.stat(RemoteFolders.literal(source));
    if (attrs.isDir()) {
      if (!destination.mkdir() && !destination.isDirectory())
        throw new IOException("Cannot create " + destination.getName());
      for (ChannelSftp.LsEntry child : channel.ls(RemoteFolders.literal(source))) {
        String childName = child.getFilename();
        if (childName.equals(".") || childName.equals("..")) continue;
        copyRemoteToLocal(channel, joinRemote(source, childName), destination);
      }
      return;
    }
    try (java.io.OutputStream out = new java.io.FileOutputStream(destination)) {
      channel.get(RemoteFolders.literal(source), out);
    }
  }

  private void copyLocalToRemote(ChannelSftp channel, File source, String destination) throws Exception {
    if (source.isDirectory()) {
      try { channel.mkdir(RemoteFolders.literal(destination)); } catch (Exception ignored) {}
      File[] children = source.listFiles();
      if (children != null) for (File child : children)
        copyLocalToRemote(channel, child, joinRemote(destination, child.getName()));
      return;
    }
    try (java.io.InputStream in = new java.io.FileInputStream(source)) {
      channel.put(in, RemoteFolders.literal(destination));
    }
  }

  private void confirmDelete(File file) {
    new AlertDialog.Builder(activity)
        .setTitle("Delete " + file.getName() + "?")
        .setMessage(file.isDirectory()
            ? "This permanently deletes the folder and everything inside it."
            : "This permanently deletes the file.")
        .setPositiveButton("DELETE", (dialog, which) -> {
          setStatus("Deleting " + file.getName() + "…", CYAN);
          new Thread(() -> {
            String failure = null;
            try {
              FileOps.delete(file);
            } catch (Exception error) {
              logError("delete-failed", error);
              failure = "Failed: " + error.getMessage();
            }
            final String problem = failure;
            main.post(() -> {
              if (activity == null) return;
              if (problem != null) {
                setStatus(problem, RED);
                return;
              }
              setStatus("Deleted " + file.getName() + ".", GREEN);
              open(current);
            });
          }, "files-delete").start();
        })
        .setNegativeButton("CANCEL", null)
        .show();
  }

  private void rename(File file) {
    EditText input = field(file.getName());
    LinearLayout box = new LinearLayout(activity);
    box.setPadding(dp(16), dp(8), dp(16), 0);
    box.addView(input, new LinearLayout.LayoutParams(-1, -2));
    new AlertDialog.Builder(activity)
        .setTitle("Rename")
        .setView(box)
        .setPositiveButton("RENAME", (dialog, which) -> {
          String name = input.getText().toString().trim();
          if (name.isEmpty() || name.contains("/")) {
            setStatus("Enter a valid file name.", RED);
            return;
          }
          File target = new File(file.getParentFile(), name);
          if (target.exists()) {
            setStatus("A file with that name already exists.", RED);
            return;
          }
          if (file.renameTo(target)) {
            setStatus("Renamed to " + name + ".", GREEN);
            open(current);
          } else {
            logError("rename-failed", new Exception("Cannot rename " + file.getAbsolutePath()));
            setStatus("Rename failed.", RED);
          }
        })
        .setNegativeButton("CANCEL", null)
        .show();
  }

  private void newFolder() {
    final org.json.JSONObject profile = remoteTargetProfile();
    if (profile == null && current == null) { setStatus("Open a folder first.", RED); return; }
    EditText input = field("New folder");
    LinearLayout box = new LinearLayout(activity);
    box.setPadding(dp(16), dp(8), dp(16), 0);
    box.addView(input, new LinearLayout.LayoutParams(-1, -2));
    new AlertDialog.Builder(activity)
        .setTitle("New folder")
        .setView(box)
        .setPositiveButton("CREATE", (dialog, which) -> {
          String name = input.getText().toString().trim();
          if (name.isEmpty() || name.contains("/")) {
            setStatus("Enter a valid folder name.", RED);
            return;
          }
          if (profile != null) {
            createRemoteFolder(profile, name);
            return;
          }
          File target = new File(current, name);
          if (target.mkdir()) {
            setStatus("Created " + name + ".", GREEN);
            open(current);
          } else {
            logError("mkdir-failed", new Exception("Cannot create " + target.getAbsolutePath()));
            setStatus("Could not create the folder.", RED);
          }
        })
        .setNegativeButton("CANCEL", null)
        .show();
  }

  private void createRemoteFolder(org.json.JSONObject profile, String name) {
    final String parent = remotePath;
    if (parent == null) return;
    setStatus("Creating " + name + "…", CYAN);
    remoteWorker.execute(() -> {
      String failure = null;
      try {
        RemoteFolders.connect(profile, channel ->
            channel.mkdir(RemoteFolders.literal(joinRemote(parent, name))));
      } catch (Exception error) {
        logError("remote-mkdir-failed", error);
        failure = error.getMessage();
      }
      final String problem = failure;
      main.post(() -> {
        if (activity == null) return;
        if (problem != null) {
          setStatus("Could not create the folder: " + problem, RED);
          return;
        }
        setStatus("Created " + name + ".", GREEN);
        listRemote(profile, parent);
      });
    });
  }

  private void jumpToPath() {
    EditText input = field(current == null ? "/" : current.getAbsolutePath());
    LinearLayout box = new LinearLayout(activity);
    box.setPadding(dp(16), dp(8), dp(16), 0);
    box.addView(input, new LinearLayout.LayoutParams(-1, -2));
    new AlertDialog.Builder(activity)
        .setTitle("Open path")
        .setView(box)
        .setPositiveButton("OPEN", (dialog, which) -> {
          String path = input.getText().toString().trim();
          if (path.isEmpty()) return;
          File directory = new File(path);
          if (!directory.isDirectory()) {
            setStatus("Not a readable folder: " + path, RED);
            return;
          }
          open(directory);
        })
        .setNegativeButton("CANCEL", null)
        .show();
  }

  private void details(File file) {
    StringBuilder text = new StringBuilder();
    text.append("Path: ").append(file.getAbsolutePath()).append('\n');
    text.append("Type: ").append(file.isDirectory() ? "folder"
        : isPdf(file) ? "PDF document" : FileOps.isText(file) ? "text file" : "binary file")
        .append('\n');
    if (file.isFile()) text.append("Size: ").append(FileOps.size(file.length()))
        .append(" (").append(file.length()).append(" bytes)\n");
    if (file.isDirectory()) text.append("Entries: ").append(FileOps.countChildren(file)).append('\n');
    text.append("Modified: ").append(FileOps.date(file.lastModified())).append('\n');
    text.append("Readable: ").append(file.canRead() ? "yes" : "no").append('\n');
    text.append("Writable: ").append(file.canWrite() ? "yes" : "no").append('\n');
    text.append("Executable: ").append(file.canExecute() ? "yes" : "no");
    new AlertDialog.Builder(activity)
        .setTitle(file.getName())
        .setMessage(text.toString())
        .setPositiveButton("CLOSE", null)
        .show();
  }

  // ------------------------------------------------------------------ viewer

  private LinearLayout buildViewerScreen() {
    LinearLayout root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(9), dp(7), dp(9), dp(7));

    LinearLayout header = new LinearLayout(activity);
    header.setGravity(Gravity.CENTER_VERTICAL);
    viewerTitle = label("TEXT", 15, CYAN);
    viewerTitle.setSingleLine(true);
    viewerTitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
    viewerTitle.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
    header.addView(viewerTitle, new LinearLayout.LayoutParams(0, -2, 1));
    header.addView(chip("DROP", this::closeViewer), new LinearLayout.LayoutParams(dp(58), dp(30)));
    root.addView(header);

    ScrollView scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    viewerBody = label("", 11, TEXT);
    viewerBody.setTypeface(Typeface.MONOSPACE);
    viewerBody.setTextIsSelectable(true);
    viewerBody.setPadding(dp(6), dp(6), dp(6), dp(6));
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(SURFACE);
    frame.setCornerRadius(dp(8));
    frame.setStroke(dp(1), BORDER);
    viewerBody.setBackground(frame);
    scroll.addView(viewerBody, new ScrollView.LayoutParams(-1, -2));
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    return root;
  }

  private void viewText(File file) {
    viewerTitle.setText(file.getName());
    viewerBody.setText("Loading…");
    show(viewerScreen);
    final File target = file;
    new Thread(() -> {
      String text;
      try {
        text = FileOps.readText(target);
      } catch (Exception error) {
        logError("read-failed", error);
        text = "Could not read this file: " + error.getMessage();
      }
      final String body = text;
      main.post(() -> {
        if (activity != null) viewerBody.setText(body);
      });
    }, "files-view").start();
  }

  private void closeViewer() {
    show(listScreen);
  }

  // ------------------------------------------------------------------ PDF viewer

  private LinearLayout buildPdfScreen() {
    LinearLayout root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(9), dp(7), dp(9), dp(7));

    LinearLayout header = new LinearLayout(activity);
    header.setGravity(Gravity.CENTER_VERTICAL);
    pdfTitle = label("PDF", 15, CYAN);
    pdfTitle.setSingleLine(true);
    pdfTitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
    pdfTitle.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
    header.addView(pdfTitle, new LinearLayout.LayoutParams(0, -2, 1));
    header.addView(chip("DROP", this::closePdf), new LinearLayout.LayoutParams(dp(58), dp(30)));
    root.addView(header);

    LinearLayout controls = new LinearLayout(activity);
    controls.setGravity(Gravity.CENTER_VERTICAL);
    controls.addView(chip("‹", () -> pdfShiftPage(-1)), new LinearLayout.LayoutParams(0, dp(30), 1));
    pdfPageLabel = label("— / —", 10, MUTED);
    pdfPageLabel.setGravity(Gravity.CENTER);
    controls.addView(pdfPageLabel, new LinearLayout.LayoutParams(0, dp(30), 2));
    controls.addView(chip("›", () -> pdfShiftPage(1)), new LinearLayout.LayoutParams(0, dp(30), 1));
    controls.addView(chip("−", () -> pdfSetZoom(pdfZoom - .25f)), new LinearLayout.LayoutParams(0, dp(30), 1));
    controls.addView(chip("+", () -> pdfSetZoom(pdfZoom + .25f)), new LinearLayout.LayoutParams(0, dp(30), 1));
    root.addView(controls);

    HorizontalScrollView horizontal = new HorizontalScrollView(activity);
    horizontal.setHorizontalScrollBarEnabled(true);
    ScrollView vertical = new ScrollView(activity);
    vertical.setFillViewport(true);
    pdfImage = new ImageView(activity);
    pdfImage.setAdjustViewBounds(true);
    pdfImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
    vertical.addView(pdfImage, new ScrollView.LayoutParams(-2, -2));
    horizontal.addView(vertical, new HorizontalScrollView.LayoutParams(-2, -1));
    root.addView(horizontal, new LinearLayout.LayoutParams(-1, 0, 1));
    return root;
  }

  private void openPdf(File file) {
    closePdfRenderer();
    try {
      pdfDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
      pdfRenderer = new PdfRenderer(pdfDescriptor);
      pdfPageCount = pdfRenderer.getPageCount();
      pdfPage = 0;
      pdfZoom = 1f;
    } catch (Exception error) {
      logError("pdf-open-failed", error);
      closePdfRenderer();
      setStatus("Cannot open PDF: " + error.getMessage(), RED);
      details(file);
      return;
    }
    pdfTitle.setText(file.getName());
    show(pdfScreen);
    renderPdfPage();
  }

  private void pdfShiftPage(int delta) {
    if (pdfRenderer == null) return;
    int next = Math.max(0, Math.min(pdfPageCount - 1, pdfPage + delta));
    if (next == pdfPage) return;
    pdfPage = next;
    renderPdfPage();
  }

  private void pdfSetZoom(float zoom) {
    if (pdfRenderer == null) return;
    float limited = Math.max(.5f, Math.min(3f, zoom));
    if (Math.abs(limited - pdfZoom) < .01f) return;
    pdfZoom = limited;
    renderPdfPage();
  }

  private void renderPdfPage() {
    PdfRenderer renderer = pdfRenderer;
    if (renderer == null) return;
    final int page = pdfPage;
    final float zoom = pdfZoom;
    pdfPageLabel.setText((page + 1) + " / " + pdfPageCount
        + String.format(Locale.US, " · %.0f%%", zoom * 100));
    setStatus("Rendering page " + (page + 1) + "…", MUTED);
    new Thread(() -> {
      Bitmap bitmap = null;
      String failure = null;
      try {
        synchronized (this) {
          if (pdfRenderer != renderer) return;
          try (PdfRenderer.Page rendered = renderer.openPage(page)) {
            int screen = activity.getResources().getDisplayMetrics().widthPixels;
            int width = Math.max(320, Math.min(4096, (int) ((screen - dp(24)) * zoom)));
            int height = Math.max(1, (int) (width * rendered.getHeight()
                / (float) rendered.getWidth()));
            height = Math.min(height, 6000);
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(0xffffffff);
            rendered.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
          }
        }
      } catch (Exception error) {
        logError("pdf-render-failed", error);
        failure = "Cannot render page: " + error.getMessage();
      }
      final Bitmap image = bitmap;
      final String problem = failure;
      main.post(() -> {
        if (activity == null) return;
        if (problem != null) {
          setStatus(problem, RED);
          return;
        }
        if (image == null) return;
        pdfImage.setImageBitmap(image);
        pdfImage.setLayoutParams(new ScrollView.LayoutParams(image.getWidth(), image.getHeight()));
        setStatus(pdfPageCount + " pages · zoom " + ((int) (pdfZoom * 100)) + "%", MUTED);
      });
    }, "files-pdf").start();
  }

  private void closePdf() {
    closePdfRenderer();
    show(listScreen);
  }

  private synchronized void closePdfRenderer() {
    if (pdfImage != null) pdfImage.setImageDrawable(null);
    if (pdfRenderer != null) {
      try {
        pdfRenderer.close();
      } catch (Exception ignored) {
        // Nothing else to release.
      }
      pdfRenderer = null;
    }
    if (pdfDescriptor != null) {
      try {
        pdfDescriptor.close();
      } catch (Exception ignored) {
        // Nothing else to release.
      }
      pdfDescriptor = null;
    }
    pdfPage = 0;
    pdfPageCount = 0;
  }

  // ------------------------------------------------------------------ access + helpers

  private File root(String key) {
    if ("phone".equals(key)) return Environment.getExternalStorageDirectory();
    if ("sdcard".equals(key)) return sdCardRoot == null
        ? new File("/this-sd-card-is-not-present") : sdCardRoot;
    if ("app".equals(key)) return activity.getFilesDir();
    return new File(new File(activity.getFilesDir(), "modules/data/mod1"), "debian/rootfs");
  }

  private File findSdCardRoot() {
    try {
      File primary = Environment.getExternalStorageDirectory().getCanonicalFile();
      File[] volumes = activity.getExternalFilesDirs(null);
      if (volumes == null) return null;
      for (File appDir : volumes) {
        if (appDir == null) continue;
        File volume = appDir;
        for (int i = 0; i < 4 && volume != null; i++) volume = volume.getParentFile();
        if (volume == null) continue;
        File candidate = volume.getCanonicalFile();
        if (!candidate.equals(primary) && Environment.isExternalStorageRemovable(candidate)
            && candidate.isDirectory() && candidate.canRead()) return candidate;
      }
    } catch (Exception error) { logError("sd-card-discovery-failed", error); }
    return null;
  }

  private boolean needsAllFiles() {
    return android.os.Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager();
  }

  private boolean isPhonePath(File directory) {
    String path = directory.getAbsolutePath();
    return path.startsWith("/storage") || path.startsWith("/sdcard")
        || path.startsWith("/mnt/media_rw");
  }

  private void requestAllFiles() {
    try {
      Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
          Uri.parse("package:" + activity.getPackageName()));
      activity.startActivity(intent);
      setStatus("Enable All files access, then return here.", CYAN);
    } catch (Exception error) {
      try {
        activity.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
      } catch (Exception failure) {
        logError("permission-failed", failure);
        setStatus("Open system Settings → Apps → oTraiL → Permissions manually.", RED);
      }
    }
  }

  @Override public void resume() {
    if (activity == null) return;
    if (current != null && isPhonePath(current) && !needsAllFiles()) open(current);
  }

  @Override public void pause() {}

  @Override public void close() {
    searchGeneration++;
    if(scheduledSearch!=null)main.removeCallbacks(scheduledSearch);
    searches.shutdownNow();
    remoteWorker.shutdownNow();
    closePdfRenderer();
    activity = null;
    host = null;
    container = null;
    listScreen = null;
    viewerScreen = null;
    pdfScreen = null;
    entriesList = null;
  }

  private void show(View screen) {
    listScreen.setVisibility(screen == listScreen ? View.VISIBLE : View.GONE);
    viewerScreen.setVisibility(screen == viewerScreen ? View.VISIBLE : View.GONE);
    pdfScreen.setVisibility(screen == pdfScreen ? View.VISIBLE : View.GONE);
    if (addButton != null)
      addButton.setVisibility(screen == listScreen ? View.VISIBLE : View.GONE);
  }

  private void setStatus(String text, int color) {
    if (status == null) return;
    status.setText(text);
    status.setTextColor(color);
  }

  /** Report failures to the LOGGER module through the host event log. */
  private void logError(String action, Throwable error) {
    Host owner = host;
    if (owner == null) return;
    try {
      String message = error.getMessage();
      owner.log(action, error.getClass().getSimpleName()
          + (message == null || message.isEmpty() ? "" : ": " + message));
    } catch (Throwable ignored) {
      // Logging must never break the module.
    }
  }

  private TextView note(String text) {
    TextView view = label(text, 11, MUTED);
    view.setPadding(dp(6), dp(12), dp(6), dp(12));
    return view;
  }

  private TextView label(String text, int size, int color) {
    TextView view = new TextView(activity);
    view.setText(text);
    view.setTextSize(size);
    view.setTextColor(color);
    view.setIncludeFontPadding(false);
    view.setPadding(dp(2), dp(2), dp(2), dp(2));
    return view;
  }

  private EditText field(String value) {
    EditText input = new EditText(activity);
    input.setText(value);
    input.setTextSize(12);
    input.setTextColor(TEXT);
    input.setHintTextColor(0xff5f6f80);
    input.setSingleLine(true);
    input.setPadding(dp(9), dp(7), dp(9), dp(7));
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(SURFACE_ALT);
    frame.setCornerRadius(dp(7));
    frame.setStroke(dp(1), BORDER);
    input.setBackground(frame);
    return input;
  }

  private Button chip(String text, Runnable action) {
    Button button = new NormalizedButton(activity);
    button.setBackgroundTintList(null);
    button.setStateListAnimator(null);
    button.setText(text);
    button.setTextSize(9);
    button.setTextColor(CYAN);
    button.setAllCaps(false);
    button.setSingleLine(true);
    button.setEllipsize(TextUtils.TruncateAt.END);
    button.setMinHeight(0);
    button.setMinimumHeight(0);
    button.setMinWidth(0);
    button.setMinimumWidth(0);
    button.setPadding(dp(4), 0, dp(4), 0);
    GradientDrawable frame = new GradientDrawable();
    frame.setColor(0xff000000);
    frame.setCornerRadius(dp(7));
    frame.setStroke(dp(1), BORDER);
    button.setBackground(frame);
    button.setOnClickListener(v -> {
      try {
        action.run();
      } catch (Throwable error) {
        logError("action-failed", error);
        String message = error.getMessage();
        setStatus(message == null ? error.getClass().getSimpleName() : message, RED);
      }
    });
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(30));
    p.setMargins(dp(2), 0, dp(2), 0);
    button.setLayoutParams(p);
    return button;
  }

  private int dp(int value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }
}
