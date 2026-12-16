package in.otrail.extensions.docs;

import android.content.Context;
import android.net.*;
import android.os.Process;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * The broker owns the TP shell process; editor views only own connections to it. A second
 * same-UID control socket carries reset requests that stay independent of blocked terminal
 * input/output. Reset retires this broker and its process, then the client attaches a fresh one.
 */
final class TpPty {
  private final LocalServerSocket server;
  private final LocalServerSocket control;
  private final java.lang.Process shell;
  private final File tty;
  private final List<LocalSocket> clients=new ArrayList<>();
  private final byte[] history=new byte[256*1024];
  private int end,count;
  private volatile boolean dead;

  private static String dataName(Context app){return app.getPackageName()+".tp.pty."+Process.myPid();}
  private static String controlName(Context app){return app.getPackageName()+".tp.ctl."+Process.myPid();}

  static LocalSocket attach(Context app,File data,File god) throws IOException {
    Context ctx=app.getApplicationContext();
    String name=dataName(ctx);
    // The host may load a fresh DEX class loader for every module activity.
    synchronized(ctx){
      LocalSocket client=connect(ctx,name);
      if(client!=null)return client;
      IOException last=null;
      long deadline=System.currentTimeMillis()+3500;
      while(System.currentTimeMillis()<deadline){
        client=connect(ctx,name);
        if(client!=null)return client;
        LocalServerSocket listener=null;
        try{
          listener=new LocalServerSocket(name);
          try{new TpPty(listener,ctx,data,god);}
          catch(IOException|RuntimeException e){listener.close();throw e;}
          last=new IOException("Terminal broker did not accept a connection");
        }catch(IOException bind){
          last=bind;
          if(listener!=null)try{listener.close();}catch(IOException ignored){}
          if(bind.getMessage()!=null && bind.getMessage().startsWith("Install"))throw bind;
        }
        try{Thread.sleep(100);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();break;}
      }
      throw last!=null?last:new IOException("Cannot start terminal");
    }
  }

  private static LocalSocket connect(Context ctx,String name) throws IOException {
    LocalSocket client=new LocalSocket();
    try{client.connect(new LocalSocketAddress(name));}
    catch(IOException missing){client.close();return null;}
    try{
      if(client.getPeerCredentials().getUid()!=Process.myUid()){
        client.close();
        throw new IOException("Unexpected terminal owner");
      }
    }catch(IOException e){try{client.close();}catch(IOException ignored){}throw e;}
    return client;
  }

  /** Ask the live broker to retire over the control socket. Returns false when none is listening. */
  static boolean requestReset(Context app){
    Context ctx=app.getApplicationContext();
    LocalSocket ctl=new LocalSocket();
    try{
      ctl.connect(new LocalSocketAddress(controlName(ctx)));
      if(ctl.getPeerCredentials().getUid()!=Process.myUid()){
        ctl.close();return false;
      }
      OutputStream out=ctl.getOutputStream();
      out.write(1);out.flush();
      return true;
    }catch(IOException missing){return false;}
    finally{try{ctl.close();}catch(IOException ignored){}}
  }

  private TpPty(LocalServerSocket listener,Context app,File data,File god)throws IOException {
    server=listener;
    File root=new File(god,"debian/rootfs");
    if(!new File(root,"usr/bin/bash").isFile())throw new IOException("Install the shared Debian image in GOD first.");
    LocalServerSocket ctl=null;
    File ttyFile=null;
    java.lang.Process started=null;
    try{
      ctl=new LocalServerSocket(controlName(app));
      ttyFile=File.createTempFile("tp-tty-",".path",data);
      File lib=new File(app.getApplicationInfo().nativeLibraryDir);
      List<String> cmd=new ArrayList<>(Arrays.asList(new File(lib,"libproot.so").getPath(),"--kill-on-exit","--link2symlink","-0","-r",root.getCanonicalPath()));
      for(String path:new String[]{"/dev","/proc","/sys","/apex","/system","/vendor"})
        if(new File(path).exists()){cmd.add("-b");cmd.add(path);}
      Collections.addAll(cmd,"-b",data.getCanonicalPath()+":/tp-data","-w","/root","/usr/bin/script","-qfec",
        "tty > /tp-data/"+ttyFile.getName()+"; exec /usr/bin/bash --noprofile --norc -i","/dev/null");
      ProcessBuilder pb=in.otrail.modules.DebianMounts.launch(app,cmd).redirectErrorStream(true);
      Map<String,String> env=pb.environment();env.put("TERM","xterm-256color");env.put("HOME","/root");
      env.put("LANG","C.UTF-8");env.put("SHELL","/usr/bin/bash");
      env.put("PATH","/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
      env.put("PROOT_TMP_DIR",app.getCacheDir().getPath());
      env.put("PROOT_LOADER",new File(lib,"libprootloader.so").getPath());
      started=pb.start();
    }catch(IOException|RuntimeException e){
      if(ctl!=null)try{ctl.close();}catch(IOException ignored){}
      if(ttyFile!=null)ttyFile.delete();
      throw e;
    }
    control=ctl;tty=ttyFile;shell=started;
    new Thread(this::accept,"tp-attach").start();
    new Thread(this::controlLoop,"tp-control").start();
    new Thread(this::pump,"tp-output").start();
  }

  private void accept(){
    try { while(!dead){
      LocalSocket c=server.accept();
      try {
        if(c.getPeerCredentials().getUid()!=Process.myUid()){c.close();continue;}
        byte[] snapshot;
        synchronized(this){
          int start=(end-count+history.length)%history.length,first=Math.min(count,history.length-start);
          snapshot=new byte[count];
          System.arraycopy(history,start,snapshot,0,first);
          if(count-first>0)System.arraycopy(history,0,snapshot,first,count-first);
          clients.add(c);
        }
        c.setSoTimeout(1500);
        OutputStream out=c.getOutputStream();
        if(snapshot.length>0)out.write(snapshot);
        out.flush();
        c.setSoTimeout(0);
        new Thread(()->read(c),"tp-input").start();
      }catch(IOException e){c.close();}
    }}catch(IOException closed){}
  }

  private void controlLoop(){
    try{
      while(!dead){
        LocalSocket c=control.accept();
        try{
          if(c.getPeerCredentials().getUid()!=Process.myUid()){c.close();continue;}
          int op=c.getInputStream().read();
          try{c.close();}catch(IOException ignored){}
          if(op==1){retire();return;}
        }catch(IOException e){try{c.close();}catch(IOException ignored){}}
      }
    }catch(IOException closed){}
  }

  /** Stop accepting connections first so a fresh broker can bind, then end the owned process. */
  private void retire(){
    dead=true;
    try{server.close();}catch(IOException ignored){}
    try{control.close();}catch(IOException ignored){}
    List<LocalSocket> snapshot;
    synchronized(this){snapshot=new ArrayList<>(clients);clients.clear();}
    for(LocalSocket c:snapshot)try{c.close();}catch(IOException ignored){}
    killShell();
  }

  private void killShell(){
    try{shell.getOutputStream().close();}catch(IOException ignored){}
    shell.destroy();
    try{
      if(!shell.waitFor(1200,TimeUnit.MILLISECONDS)){
        shell.destroyForcibly();
        shell.waitFor(800,TimeUnit.MILLISECONDS);
      }
    }catch(InterruptedException interrupted){
      Thread.currentThread().interrupt();
      shell.destroyForcibly();
    }
    try{
      if(shell.isAlive())Process.sendSignal((int)shell.pid(),9);
    }catch(Exception ignored){}
    tty.delete();
  }

  private void read(LocalSocket c){
    try{ DataInputStream in=new DataInputStream(c.getInputStream());
      while(true){
        int op=in.readUnsignedByte();
        if(op==1){
          int n=in.readInt();if(n<0||n>1048576)break;byte[] b=new byte[n];in.readFully(b);
          synchronized(shell){shell.getOutputStream().write(b);shell.getOutputStream().flush();}
        }else if(op==2){
          int cols=in.readUnsignedShort(),rows=in.readUnsignedShort();
          String dev=new String(java.nio.file.Files.readAllBytes(tty.toPath()),StandardCharsets.UTF_8).trim();
          if(dev.matches("/dev/pts/[0-9]+")&&cols>=2&&rows>=1)
            new ProcessBuilder("/system/bin/stty","-F",dev,"cols",""+cols,"rows",""+rows).start().waitFor();
        }else break;
      }
    }catch(IOException e){}catch(InterruptedException e){Thread.currentThread().interrupt();}
    finally{synchronized(this){clients.remove(c);}try{c.close();}catch(IOException ignored){}}
  }

  private void pump(){
    try(InputStream in=shell.getInputStream()){
      byte[] buf=new byte[8192];int n;
      while((n=in.read(buf))!=-1){
        List<LocalSocket> targets;
        synchronized(this){
          for(int i=0;i<n;i++){history[end]=buf[i];end=(end+1)%history.length;}
          count=Math.min(history.length,count+n);
          targets=new ArrayList<>(clients);
        }
        // Never hold the history/client lock across socket writes.
        for(LocalSocket c:targets){
          try{c.getOutputStream().write(buf,0,n);}
          catch(IOException e){
            synchronized(this){clients.remove(c);}
            try{c.close();}catch(IOException ignored){}
          }
        }
      }
    }catch(IOException ignored){}finally{
      dead=true;
      try{server.close();}catch(IOException ignored){}
      try{control.close();}catch(IOException ignored){}
      List<LocalSocket> snapshot;
      synchronized(this){snapshot=new ArrayList<>(clients);clients.clear();}
      for(LocalSocket c:snapshot)try{c.close();}catch(IOException ignored){}
      tty.delete();
      try{if(shell.isAlive())shell.destroy();}catch(Exception ignored){}
    }
  }
}
