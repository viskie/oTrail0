package in.otrail.extensions.mod1;

import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipFile;

/** Files are private to the tab; the FIFO carries only run/stop tokens. */
final class Capsules implements Closeable {
  final File dir;
  private final AtomicBoolean busy=new AtomicBoolean();
  private volatile boolean closed;
  Capsules(File data,File archive)throws Exception{
    dir=Files.createTempDirectory(data.toPath(),"capsule-").toFile();
    try(ZipFile zip=new ZipFile(archive);InputStream in=zip.getInputStream(zip.getEntry("capsule.rc"))){
      Files.copy(in,new File(dir,"rc").toPath());Os.mkfifo(new File(dir,"in").getPath(),0600);
    }catch(Exception e){close();throw e;}
  }
  private void signal(String message)throws Exception{
    FileDescriptor fd=Os.open(new File(dir,"in").getPath(),OsConstants.O_WRONLY|OsConstants.O_NONBLOCK|OsConstants.O_CLOEXEC,0);
    try{byte[] bytes=(message+"\n").getBytes(StandardCharsets.US_ASCII);Os.write(fd,bytes,0,bytes.length);}
    finally{Os.close(fd);}
  }
  String run(String source)throws Exception{
    if(!busy.compareAndSet(false,true))throw new IOException("A capsule is already running in this tab");
    try{
      File exit=new File(dir,"exit");Files.deleteIfExists(exit.toPath());
      Files.write(new File(dir,"script").toPath(),("if [ -n \"$OTRAIL_COMMANDS\" ]; then . \"$OTRAIL_COMMANDS/rc\"; fi\n"+source).getBytes(StandardCharsets.UTF_8));
      signal("run");long deadline=android.os.SystemClock.elapsedRealtime()+24000;
      while(!exit.isFile()){
        if(closed)throw new IOException("Tab closed");
        if(android.os.SystemClock.elapsedRealtime()>deadline)throw new IOException("Capsule worker did not respond");
        Thread.sleep(70);
      }
      byte[] bytes=new byte[32768];int used=0,n;
      try(InputStream stream=new FileInputStream(new File(dir,"output"))){
        while(used<bytes.length && (n=stream.read(bytes,used,bytes.length-used))>0)used+=n;
      }
      return "Exit "+new String(Files.readAllBytes(exit.toPath()),StandardCharsets.US_ASCII).trim()+"\n"+
          new String(bytes,0,used,StandardCharsets.UTF_8);
    }finally{busy.set(false);}
  }
  public void close(){
    closed=true;try{signal("stop");}catch(Exception ignored){}
    File[] children=dir.listFiles();if(children!=null)for(File child:children)child.delete();dir.delete();
  }
}
