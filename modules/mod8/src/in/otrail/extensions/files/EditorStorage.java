package in.otrail.extensions.files;

import android.content.Context;
import android.net.Uri;
import com.jcraft.jsch.*;
import java.io.*;
import java.nio.file.*;
import java.util.UUID;

/** File references contain the profile ID and path. Credentials stay in the FILES keystore. */
public final class EditorStorage {
  static Uri remote(String id,String path) {
    return new Uri.Builder().scheme("otrail-sftp").authority(id).path(path).build();
  }
  public static boolean remote(Uri uri) { return "otrail-sftp".equals(uri.getScheme()); }

  public static byte[] read(Context context,Uri uri,int limit) throws Exception {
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

  public static void write(Context context,Uri uri,byte[] bytes) throws Exception {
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
