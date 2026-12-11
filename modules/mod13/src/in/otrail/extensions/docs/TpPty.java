package in.otrail.extensions.docs;

import android.content.Context;
import android.net.*;
import android.os.Process;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** The broker owns the process; editor views only own connections to it. */
final class TpPty {
  private final LocalServerSocket server;
  private final java.lang.Process shell;
  private final File tty;
  private final List<LocalSocket> clients=new ArrayList<>();
  private final byte[] history=new byte[256*1024];
  private int end,count;

  static LocalSocket attach(Context app,File data,File god) throws IOException {
    String name=app.getPackageName()+".tp.pty."+Process.myPid();
    // The host may load a fresh DEX class loader for every module activity.
    synchronized(app.getApplicationContext()) {
      LocalSocket client=new LocalSocket();
      try { client.connect(new LocalSocketAddress(name)); }
      catch(IOException missing) {
        client.close();
        LocalServerSocket listener=new LocalServerSocket(name);
        try { new TpPty(listener,app.getApplicationContext(),data,god); }
        catch(IOException|RuntimeException e){listener.close();throw e;}
        client=new LocalSocket(); client.connect(new LocalSocketAddress(name));
      }
      if(client.getPeerCredentials().getUid()!=Process.myUid()){client.close();throw new IOException("Unexpected terminal owner");}
      return client;
    }
  }

  private TpPty(LocalServerSocket listener,Context app,File data,File god)throws IOException {
    server=listener;
    File root=new File(god,"debian/rootfs");
    if(!new File(root,"usr/bin/bash").isFile())throw new IOException("Install the shared Debian image in GOD first.");
    tty=File.createTempFile("tp-tty-",".path",data);
    File lib=new File(app.getApplicationInfo().nativeLibraryDir);
    List<String> cmd=new ArrayList<>(Arrays.asList(new File(lib,"libproot.so").getPath(),"--kill-on-exit","--link2symlink","-0","-r",root.getCanonicalPath()));
    for(String path:new String[]{"/dev","/proc","/sys","/apex","/system","/vendor"})
      if(new File(path).exists()){cmd.add("-b");cmd.add(path);}
    Collections.addAll(cmd,"-b",data.getCanonicalPath()+":/tp-data","-w","/root","/usr/bin/script","-qfec",
      "tty > /tp-data/"+tty.getName()+"; exec /usr/bin/bash --noprofile --norc -i","/dev/null");
    ProcessBuilder pb=in.otrail.modules.DebianMounts.launch(app,cmd).redirectErrorStream(true);
    Map<String,String> env=pb.environment();env.put("TERM","xterm-256color");env.put("HOME","/root");
    env.put("LANG","C.UTF-8");env.put("SHELL","/usr/bin/bash");env.put("PATH","/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
    env.put("PROOT_TMP_DIR",app.getCacheDir().getPath());env.put("PROOT_LOADER",new File(lib,"libprootloader.so").getPath());
    shell=pb.start();
    new Thread(this::accept,"tp-attach").start();new Thread(this::pump,"tp-output").start();
  }

  private void accept(){
    try { while(true){
      LocalSocket c=server.accept();
      try {
        if(c.getPeerCredentials().getUid()!=Process.myUid()){c.close();continue;}
        c.setSoTimeout(1500);
        synchronized(this){
          int start=(end-count+history.length)%history.length,first=Math.min(count,history.length-start);
          OutputStream out=c.getOutputStream();out.write(history,start,first);out.write(history,0,count-first);
          clients.add(c);
        }
        c.setSoTimeout(0);
        new Thread(()->read(c),"tp-input").start();
      }catch(IOException e){c.close();}
    }}catch(IOException closed){}
  }

  private void read(LocalSocket c){
    try { DataInputStream in=new DataInputStream(c.getInputStream());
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
      while((n=in.read(buf))!=-1)synchronized(this){
        for(int i=0;i<n;i++){history[end]=buf[i];end=(end+1)%history.length;}
        count=Math.min(history.length,count+n);
        for(Iterator<LocalSocket> it=clients.iterator();it.hasNext();){
          LocalSocket c=it.next();try{c.getOutputStream().write(buf,0,n);}catch(IOException e){it.remove();c.close();}
        }
      }
    }catch(IOException ignored){}finally{
      try{server.close();}catch(IOException ignored){}
      synchronized(this){for(LocalSocket c:clients)try{c.close();}catch(IOException ignored){}clients.clear();}
      tty.delete();shell.destroy();
    }
  }
}
