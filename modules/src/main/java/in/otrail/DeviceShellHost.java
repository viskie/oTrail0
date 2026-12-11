package in.otrail;

import android.content.Context;
import in.otrail.modules.DeviceShellV1;
import java.io.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** ABI v1 is an argv-only PTY launcher and bounded compute worker, private to the app UID. */
public final class DeviceShellHost {
  public static final int API=1;
  private static final Semaphore gpu=new Semaphore(1);
  private DeviceShellHost(){}
  public static DeviceShellV1.Runtime open(Context c)throws Exception{
    ModuleStore store=new ModuleStore(c);
    String active=store.active("mod15");
    for(SignedModuleCatalog.Release r:store.catalog(false)){
      if(!"mod15".equals(r.id()) || !active.equals(r.version()))continue;
      Object mod=store.load(r);
      if(!(mod instanceof DeviceShellV1 backend))throw new IOException("Incompatible Device Shell module");
      File dir=new File(c.getFilesDir(),"modules/data/mod15");
      if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot open Device Shell workspace");
      return backend.open(c.getApplicationContext(),store.file(r),dir);
    }
    throw new IOException("Install and activate Device Shell to use this backend");
  }
  public static File tool(Context c,String tool)throws IOException{
    if(!tool.equals("pty")&&!tool.equals("vulkan")&&!tool.equals("client"))throw new IOException("Unknown native API");
    File file=new File(c.getApplicationInfo().nativeLibraryDir,"libdevice_"+tool+".so");
    if(!file.canExecute())throw new IOException("Device Shell requires the ARM64 host APK with native API 1");
    return file;
  }
  public static int compute(Context c,File shader,int count,OutputStream output)throws Exception{
    if(count!=0 && (count<64||count>65536||count%64!=0))throw new IOException("Invalid vector count");
    if(!gpu.tryAcquire()){output.write("GPU busy\n".getBytes("UTF-8"));return 75;}
    Process job=null;
    try{
      String bin=tool(c,"vulkan").getPath();
      ProcessBuilder pb=count==0?new ProcessBuilder(bin,"v1","info"):
          new ProcessBuilder(bin,"v1","dispatch",shader.getPath(),Integer.toString(count));
      job=pb.redirectErrorStream(true).start();
      if(!job.waitFor(6,TimeUnit.SECONDS)){output.write("GPU worker timed out\n".getBytes("UTF-8"));return 124;}
      try(InputStream in=job.getInputStream()){byte[] b=new byte[1024];int n,limit=4096;
        while(limit>0&&(n=in.read(b,0,Math.min(limit,b.length)))>0){output.write(b,0,n);limit-=n;}}
      return job.exitValue();
    }finally{if(job!=null&&job.isAlive()){job.destroyForcibly();job.waitFor();}gpu.release();}
  }
}
