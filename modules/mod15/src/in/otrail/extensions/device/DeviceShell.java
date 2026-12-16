package in.otrail.extensions.device;

import in.otrail.extensions.cls.NormalizedButton;

import android.app.Activity;
import android.content.*;
import android.net.*;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import in.otrail.DeviceShellHost;
import in.otrail.modules.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Downloadable Android backend, GPU command registry and trusted shell startup assets. */
public final class DeviceShell implements ModuleV1,DeviceShellV1 {
  public String id(){return "mod15";}
  private TextView status;
  private Activity owner;
  public View create(Activity a,Host host){
    owner=a;LinearLayout panel=new LinearLayout(a);panel.setOrientation(1);
    status=new TextView(a);panel.addView(status);resume();
    Button storage=new NormalizedButton(a);storage.setText("Manage shared storage access");panel.addView(storage);
    storage.setOnClickListener(v->{
      a.getPreferences(0).edit().putBoolean("deviceStorageAsked",true).apply();
      try{a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+a.getPackageName())));}
      catch(ActivityNotFoundException e){Toast.makeText(a,"Storage settings unavailable",Toast.LENGTH_LONG).show();}
    });
    Button open=new NormalizedButton(a);open.setText("Open shell manager");panel.addView(open);
    open.setOnClickListener(v->{
      try{
        if(host.moduleVersion("mod3").isEmpty())throw new IOException("Activate shell manager 2.2.0 or newer");
        a.startActivity(new Intent().setClassName(a,"in.otrail.ModuleActivity").putExtra("id","mod3").putExtra("deviceTab",true));
      }catch(Exception e){Toast.makeText(a,e.getMessage(),Toast.LENGTH_LONG).show();}
    });
    return panel;
  }
  public void resume(){if(status!=null)status.setText("Android · app permissions\nApp workspace: granted\nShared storage: "+
      (Environment.isExternalStorageManager()?"granted":owner.getPreferences(0).getBoolean("deviceStorageAsked",false)?"denied or revoked":"grantable")+
      "\nRoot, ADB and other apps’ private files: system-only\nVulkan: device capability; use gpu info");}
  public void close(){status=null;owner=null;}
  public Runtime open(Context app,File archive,File workspace)throws Exception{
    if(DeviceShellHost.API!=1)throw new IOException("Device Shell requires host API 1");
    File files=Files.createTempDirectory(workspace.toPath(),"session-").toFile();
    try(ZipFile zip=new ZipFile(archive)){
      for(String name:new String[]{"rc","help.sh","vector-add.spv"}){
        ZipEntry e=zip.getEntry(name);
        if(e==null||e.getSize()<0||e.getSize()>65536)throw new IOException("Invalid Device Shell asset "+name);
        try(InputStream in=zip.getInputStream(e)){Files.copy(in,new File(files,name).toPath());}
      }
      Files.createSymbolicLink(new File(files,"gpu").toPath(),DeviceShellHost.tool(app,"client").toPath());
      return new Session(app,files,workspace);
    }catch(Exception e){remove(files);throw e;}
  }
  static void remove(File dir){File[] children=dir.listFiles();if(children!=null)for(File child:children)child.delete();dir.delete();}
  private static final class Session implements Runtime {
    final Context app;final File dir,workspace;final String name;
    final LocalServerSocket listener;volatile boolean closed;
    Session(Context app,File dir,File workspace)throws IOException{
      this.app=app;this.dir=dir;this.workspace=workspace;
      name="otrail.compute."+UUID.randomUUID();listener=new LocalServerSocket(name);
      Thread worker=new Thread(this::serve,"device-gpu");worker.setDaemon(true);worker.start();
    }
    public File commands(){return dir;}
    public String socket(){return name;}
    public Process android(File cwd,File tty,int rows,int columns,File capsules,int tab)throws Exception{
      if(cwd==null)cwd=workspace;
      if(!cwd.isDirectory()||!android.system.Os.access(cwd.getCanonicalPath(),android.system.OsConstants.X_OK))
        throw new IOException("Android cannot enter "+cwd);
      ProcessBuilder pb=new ProcessBuilder(DeviceShellHost.tool(app,"pty").getPath(),tty.getCanonicalPath(),
          Integer.toString(rows),Integer.toString(columns)).directory(cwd).redirectErrorStream(true);
      Map<String,String> env=pb.environment();env.put("HOME",workspace.getCanonicalPath());env.put("TERM","xterm-256color");
      env.put("HISTFILE",new File(workspace,"history-"+tab).getPath());env.put("ENV",new File(capsules,"rc").getPath());env.put("OTRAIL_CAPSULE",capsules.getPath());
      env.put("SHELL","/system/bin/sh");env.put("OTRAIL_TIMEOUT","/system/bin/timeout");env.put("OTRAIL_COMMANDS",dir.getPath());
      env.put("OTRAIL_GPU_CLIENT",DeviceShellHost.tool(app,"client").getPath());env.put("OTRAIL_GPU_SOCKET",name);
      env.put("PATH",dir.getPath()+":"+env.get("PATH"));env.put("OTRAIL_BACKEND","android");return pb.start();
    }
    private void serve(){
      while(!closed){
        try(LocalSocket client=listener.accept()){
          if(client.getPeerCredentials().getUid()!=android.os.Process.myUid())continue;
          client.setSoTimeout(1500);InputStream in=client.getInputStream();
          StringBuilder request=new StringBuilder();int b;
          while(request.length()<120 && (b=in.read())!=-1 && b!='\n')request.append((char)b);
          ByteArrayOutputStream reply=new ByteArrayOutputStream();int status;
          try{status=command(request.toString(),reply);}
          catch(Exception e){reply.write((e.toString()+"\n").getBytes("UTF-8"));status=70;}
          OutputStream out=client.getOutputStream();out.write(status);reply.writeTo(out);
        }catch(IOException e){if(!closed)android.util.Log.d("DeviceShell","GPU client disconnected",e);}
      }
    }
    int command(String args,OutputStream out)throws Exception{
      if(args.equals("info"))return DeviceShellHost.compute(app,null,0,out);
      int n=1024;
      if(!args.equals("selftest")){
        if(!args.matches("run vector-add( [0-9]{1,5})?")){
          out.write("usage: gpu info | selftest | run vector-add [64..65536, multiple of 64]\n".getBytes("UTF-8"));return 64;
        }
        String[] parts=args.split(" ");if(parts.length==3)n=Integer.parseInt(parts[2]);
        if(n<64||n>65536||n%64!=0){out.write("Invalid vector size\n".getBytes("UTF-8"));return 64;}
      }
      return DeviceShellHost.compute(app,new File(dir,"vector-add.spv"),n,out);
    }
    public void close()throws IOException{closed=true;listener.close();remove(dir);}
  }
}
