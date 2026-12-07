package in.otrail;

import android.app.Activity;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Optional user-selected folder for copies of completed Resonations WAV recordings. */
final class ResonationsStorage {
  static final int PICK_FOLDER=77;
  private static final String TREE="recording_tree", FOLDER="recording_folder", MIME="audio/wav";

  private ResonationsStorage() {}

  static void choose(Activity a){
    Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
            |Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            |Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            |Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
    try{a.startActivityForResult(intent,PICK_FOLDER);}
    catch(ActivityNotFoundException e){Toast.makeText(a,"No folder picker is available",Toast.LENGTH_LONG).show();}
  }

  static void selected(Activity a,Intent data){
    Uri tree=data==null?null:data.getData();
    if(tree==null)return;
    int flags=data.getFlags()&(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    if((flags&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)==0){
      Toast.makeText(a,"That folder cannot be written to; choose another",Toast.LENGTH_LONG).show();
      return;
    }
    try {
      a.getContentResolver().takePersistableUriPermission(tree,flags);
      String name=folderName(a,tree);
      ResonationsService.prefs(a).edit().putString(TREE,tree.toString()).putString(FOLDER,name).apply();
      Toast.makeText(a,"Recordings will be saved to "+name,Toast.LENGTH_LONG).show();
    }catch(Exception e){
      Toast.makeText(a,"Cannot keep folder access: "+e.getMessage(),Toast.LENGTH_LONG).show();
    }
  }

  static String label(Context c){
    String name=ResonationsService.prefs(c).getString(FOLDER,"");
    return name.isBlank()?"App-private storage (not visible in Files)":name;
  }

  static void clear(Context c){
    ResonationsService.prefs(c).edit().remove(TREE).remove(FOLDER).apply();
  }

  static boolean hasFolder(Context c){
    String tree=ResonationsService.prefs(c).getString(TREE,"");
    return !tree.isBlank();
  }

  static List<File> privateRecordings(Context c){
    File root=new File(c.getFilesDir(),"transferred-media");
    File[] files=root.listFiles((dir,name)->name.toLowerCase(Locale.ROOT).endsWith(".wav"));
    if(files==null)return List.of();
    List<File> result=new ArrayList<>(Arrays.asList(files));
    result.sort(Comparator.comparing(File::getName));
    return List.copyOf(result);
  }

  /** Copies a completed private WAV into the chosen folder. Returns false when already present. */
  static boolean copyToFolder(Context c,File source)throws IOException{
    Uri tree=tree(c);
    if(tree==null)return false;
    String name=source.getName();
    if(existingNames(c,tree).contains(name))return false;
    Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
    Uri document=DocumentsContract.createDocument(c.getContentResolver(),parent,MIME,name);
    if(document==null)throw new IOException("The folder did not create the file");
    boolean complete=false;
    long copied=0;
    try {
      try(InputStream in=new FileInputStream(source);
          OutputStream out=c.getContentResolver().openOutputStream(document,"w")){
        if(out==null)throw new IOException("The folder did not open the file for writing");
        byte[] buffer=new byte[65536];
        for(int n;(n=in.read(buffer))>0;){out.write(buffer,0,n);copied+=n;}
        out.flush();
      }
      if(copied!=source.length())throw new IOException("Saved copy is incomplete");
      complete=true;
      return true;
    }finally{
      if(!complete)try{DocumentsContract.deleteDocument(c.getContentResolver(),document);}catch(Exception ignored){}
    }
  }

  static void saveExisting(Activity a){
    if(!hasFolder(a)){
      Toast.makeText(a,"Choose a recording folder first",Toast.LENGTH_LONG).show();
      return;
    }
    List<File> files=privateRecordings(a);
    if(files.isEmpty()){
      Toast.makeText(a,"No completed recordings to save",Toast.LENGTH_LONG).show();
      return;
    }
    Toast.makeText(a,"Saving "+files.size()+" recording(s)…",Toast.LENGTH_SHORT).show();
    AtomicInteger saved=new AtomicInteger(),skipped=new AtomicInteger(),failed=new AtomicInteger();
    new Thread(()->{
      for(File file:files){
        try{if(copyToFolder(a,file))saved.incrementAndGet();else skipped.incrementAndGet();}
        catch(Exception error){failed.incrementAndGet();android.util.Log.w("oTraiL","Cannot save recording "+file.getName(),error);}
      }
      a.runOnUiThread(()->{
        String message="Saved "+saved.get()+" recording(s)"
            +(skipped.get()==0?"":" · "+skipped.get()+" already there")
            +(failed.get()==0?"":" · "+failed.get()+" failed");
        Toast.makeText(a,message,Toast.LENGTH_LONG).show();
      });
    },"resonations-folder-export").start();
  }

  private static Uri tree(Context c){
    String value=ResonationsService.prefs(c).getString(TREE,"");
    if(value.isBlank())return null;
    try{return Uri.parse(value);}catch(Exception e){return null;}
  }

  private static Set<String> existingNames(Context c,Uri tree)throws IOException{
    Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(
        tree,DocumentsContract.getTreeDocumentId(tree));
    Set<String> names=new HashSet<>();
    try(Cursor cursor=c.getContentResolver().query(children,
        new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
      if(cursor==null)throw new IOException("The folder cannot be read");
      while(cursor.moveToNext())if(!cursor.isNull(0))names.add(cursor.getString(0));
    }catch(RuntimeException e){throw new IOException("The folder cannot be read",e);}
    return names;
  }

  private static String folderName(Context c,Uri tree){
    String fallback=DocumentsContract.getTreeDocumentId(tree);
    int colon=fallback.lastIndexOf(':');
    if(colon>=0)fallback=fallback.substring(colon+1);
    if(fallback.isBlank())fallback="Selected folder";
    Uri document=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
    try(Cursor cursor=c.getContentResolver().query(document,
        new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
      if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))return cursor.getString(0);
    }catch(RuntimeException ignored){}
    return fallback;
  }
}
