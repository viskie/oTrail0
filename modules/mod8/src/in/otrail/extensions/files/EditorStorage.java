package in.otrail.extensions.files;

import android.content.Context;
import android.net.Uri;
import com.jcraft.jsch.*;
import java.io.*;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;
import org.json.JSONObject;

/** File references contain the profile ID and path. Credentials stay in the FILES keystore. */
public final class EditorStorage {
  static Uri remote(String id,String path) {
    return new Uri.Builder().scheme("otrail-sftp").authority(id).path(path).build();
  }
  public static boolean remote(Uri uri) {
    return "otrail-sftp".equals(uri.getScheme()) || drive(uri);
  }

  /** A Google Drive file reference: opaque profile ID, Drive item ID and display name. */
  public static Uri drive(String id, String fileId, String name) {
    return new Uri.Builder().scheme("otrail-drive").authority(id)
        .appendPath(fileId).appendPath(name == null || name.isEmpty() ? fileId : name).build();
  }

  public static boolean drive(Uri uri) { return "otrail-drive".equals(uri.getScheme()); }

  public static byte[] read(Context context,Uri uri,int limit) throws Exception {
    if(drive(uri)) return readDrive(context,uri,limit);
    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    RemoteFolders.connect(new RemoteFolders(context).read(uri.getAuthority()),channel->{
      try(InputStream in=channel.get(RemoteFolders.literal(uri.getPath()))) {
        byte[] buffer=new byte[16384];int n;
        while((n=in.read(buffer))!=-1){
          if(n>limit-bytes.size())throw new IOException("File exceeds editor size limit");
          bytes.write(buffer,0,n);
        }
      }
    });
    return bytes.toByteArray();
  }

  private static byte[] readDrive(Context context,Uri uri,final int limit) throws Exception {
    List<String> parts=uri.getPathSegments();
    if(parts.isEmpty())throw new IOException("Invalid Google Drive file reference");
    JSONObject profile;
    try { profile=new RemoteFolders(context).read(uri.getAuthority()); }
    catch(Exception removed){ throw new IOException("This Google Drive account was removed from FILES. Pick the folder again."); }
    final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    OutputStream limited=new OutputStream(){
      private void check(int extra) throws IOException {
        if(extra>limit-bytes.size())throw new IOException("File exceeds editor size limit");
      }
      @Override public void write(int value) throws IOException {
        check(1);bytes.write(value);
      }
      @Override public void write(byte[] buffer,int offset,int length) throws IOException {
        check(length);bytes.write(buffer,offset,length);
      }
    };
    GoogleDrive.download(profile,parts.get(0),limited);
    return bytes.toByteArray();
  }

  public static void write(Context context,Uri uri,byte[] bytes) throws Exception {
    if(drive(uri))throw new IOException("Google Drive files open read-only. Use Save As to save a copy.");
    if(remote(uri)){
      RemoteFolders.connect(new RemoteFolders(context).read(uri.getAuthority()),channel->replace(channel,uri.getPath(),bytes));
      return;
    }
    File target=new File(uri.getPath()).getCanonicalFile();
    Path tmp=Files.createTempFile(target.getParentFile().toPath(),".tp-", ".tmp");
    try {
      Files.write(tmp,bytes);
      if(target.exists()){
        java.util.Set<java.nio.file.attribute.PosixFilePermission> mode=Files.getPosixFilePermissions(target.toPath());
        if(!mode.equals(Files.getPosixFilePermissions(tmp)))Files.setPosixFilePermissions(tmp,mode);
      }
      Files.move(tmp,target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }finally{Files.deleteIfExists(tmp);}
  }

  static void replace(ChannelSftp channel,String path,byte[] bytes)throws Exception{
    String target=RemoteFolders.literal(path);
    SftpATTRS previous=null;
    try{previous=channel.stat(target);path=channel.realpath(path);target=RemoteFolders.literal(path);}
    catch(SftpException e){if(e.id!=ChannelSftp.SSH_FX_NO_SUCH_FILE)throw e;}
    String tmp=RemoteFolders.literal(path.substring(0,path.lastIndexOf('/')+1)+".tp-"+UUID.randomUUID()+".tmp");
    boolean moved=false;
    try{
      channel.put(new ByteArrayInputStream(bytes),tmp);
      if(previous!=null)channel.chmod(previous.getPermissions()&0777,tmp);
      channel.rename(tmp,target);moved=true;
    }finally{if(!moved)try{channel.rm(tmp);}catch(SftpException ignored){}}
  }
}
