package in.otrail.extensions.docs;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.LocalSocket;
import android.util.Base64;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.webkit.*;
import android.widget.*;
import in.otrail.modules.ModuleV1;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.zip.ZipFile;

/** An xterm viewport and hardware-key input client for the shared TP PTY. */
final class TpTerminal extends LinearLayout {
  private final WebView web;
  private final TextView status;
  private final ModuleV1.Host host;
  private ExecutorService writes=Executors.newSingleThreadExecutor();
  private volatile LocalSocket socket;
  private volatile boolean closed;
  private int font;
  private int session;
  TpTerminal(Activity activity,ModuleV1.Host host,int fontSize){
    super(activity);this.host=host;font=fontSize;setOrientation(VERTICAL);
    status=new TextView(activity);status.setText("Debian · connecting");addView(status);
    web=new WebView(activity){
      @Override public InputConnection onCreateInputConnection(EditorInfo info){return null;}
    };
    addView(web,new LayoutParams(-1,0,1));
    web.getSettings().setJavaScriptEnabled(true);web.getSettings().setAllowFileAccess(false);
    web.getSettings().setAllowContentAccess(false);web.getSettings().setBlockNetworkLoads(true);
    web.addJavascriptInterface(new Keys(),"Shell");
    web.setWebViewClient(new WebViewClient(){
      @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return true;}
      @Override public void onPageFinished(WebView v,String url){
        if(closed)return;
        web.evaluateJavascript("select(1)",null);setFont(font);
        connect();
      }
    });
    try(ZipFile zip=new ZipFile(host.packageFile());InputStream in=zip.getInputStream(zip.getEntry("terminal.html"));
        ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
      byte[] buffer=new byte[16384];int n;while((n=in.read(buffer))!=-1)bytes.write(buffer,0,n);
      web.loadData(Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP),"text/html","base64");
    }catch(Exception e){status.setText("Terminal unavailable · "+e.getMessage());}
  }
  void type(String text){queue(text.getBytes(java.nio.charset.StandardCharsets.UTF_8),0,0);}
  void setFont(int size){font=size;web.evaluateJavascript("configure(("+size+"/window.devicePixelRatio),'monospace',0,'{}',4.5)",null);}

  private void connect(){
    final int gen;
    synchronized(this){if(closed)return;gen=++session;}
    new Thread(()->{
      LocalSocket client=null;String failure=null;
      try{client=TpPty.attach(getContext().getApplicationContext(),host.privateDirectory(),host.moduleDirectory("mod1"));}
      catch(Exception e){failure=e.getMessage();}
      if(closed||gen!=session){if(client!=null)try{client.close();}catch(IOException ignored){}return;}
      if(client==null){message("Terminal · "+(failure==null?"unavailable":failure));return;}
      runSession(client,gen,false);
    },"tp-connect").start();
  }

  /** Reset restarts the broker and starts a fresh local Debian prompt; the editor stays as is. */
  void resetShell(){
    if(closed)return;
    final int gen;final LocalSocket old;
    synchronized(this){
      gen=++session;
      old=socket;socket=null;
      writes.shutdownNow();
      writes=Executors.newSingleThreadExecutor();
      setStatus("Resetting shell…");
    }
    if(old!=null)try{old.close();}catch(IOException ignored){}
    web.evaluateJavascript("if(window.active&&active.term)active.term.reset();",null);
    new Thread(()->{
      TpPty.requestReset(getContext().getApplicationContext());
      LocalSocket fresh=null;String failure=null;
      long deadline=System.currentTimeMillis()+5000;
      while(System.currentTimeMillis()<deadline){
        if(closed||gen!=session)return;
        try{
          fresh=TpPty.attach(getContext().getApplicationContext(),host.privateDirectory(),host.moduleDirectory("mod1"));
          break;
        }catch(Exception e){failure=e.getMessage();}
        try{Thread.sleep(120);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();break;}
      }
      if(closed||gen!=session){if(fresh!=null)try{fresh.close();}catch(IOException ignored){}return;}
      if(fresh==null){setStatus("Reset failed · "+(failure==null?"shell unavailable":failure));return;}
      runSession(fresh,gen,true);
    },"tp-reset").start();
  }

  private void runSession(LocalSocket client,int gen,boolean reset){
    synchronized(this){
      if(closed||gen!=session){try{client.close();}catch(IOException ignored){}return;}
      socket=client;
    }
    post(()->{
      if(closed||gen!=session)return;
      host.keepProcessAlive(true);
      status.setText(reset?"Debian · ready":"Debian · tap to type");
      web.evaluateJavascript("refit()",null);
    });
    postDelayed(()->{if(!closed&&gen==session)web.evaluateJavascript("refit()",null);},900);
    try{
      byte[] buf=new byte[8192];int n;
      while((n=client.getInputStream().read(buf))!=-1){
        if(closed||gen!=session)break;
        String data=Base64.encodeToString(buf,0,n,Base64.NO_WRAP);
        post(()->{if(!closed&&gen==session)web.evaluateJavascript("active.term.write(Uint8Array.from(atob('"+data+"'),c=>c.charCodeAt(0)))",null);});
      }
      if(!closed&&gen==session)message("Shell exited · tap Reset Shell");
    }catch(Exception e){
      if(!closed&&gen==session)message("Terminal · "+e.getMessage());
    }finally{
      synchronized(this){if(socket==client)socket=null;}
      try{client.close();}catch(IOException ignored){}
    }
  }

  private void setStatus(String text){post(()->{if(!closed)status.setText(text);});}
  private void message(String text){setStatus(text);}
  private void queue(byte[] bytes,int cols,int rows){
    final LocalSocket s;final ExecutorService pool;final int gen;
    synchronized(this){
      if(closed||socket==null)return;
      s=socket;pool=writes;gen=session;
    }
    try{pool.execute(()->{
      if(closed||gen!=session)return;
      try{DataOutputStream out=new DataOutputStream(s.getOutputStream());
        if(bytes!=null){out.writeByte(1);out.writeInt(bytes.length);out.write(bytes);}
        else{out.writeByte(2);out.writeShort(cols);out.writeShort(rows);}out.flush();
      }catch(IOException e){if(gen==session)message("Terminal input disconnected");}
    });}catch(RejectedExecutionException ignored){}
  }
  private final class Keys {
    @JavascriptInterface public void input(int id,String data){if(data!=null)queue(data.getBytes(java.nio.charset.StandardCharsets.UTF_8),0,0);}
    @JavascriptInterface public void size(int id,int cols,int rows){queue(null,Math.min(1000,Math.max(2,cols)),Math.min(1000,Math.max(1,rows)));}
    @JavascriptInterface public void focused(int id){}
    @JavascriptInterface public boolean clipboard(String value){post(()->{
      if(!closed)((ClipboardManager)getContext().getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Terminal",value));
    });return true;}
  }
  synchronized void dispose(){
    closed=true;session++;
    if(socket!=null)try{socket.close();}catch(IOException ignored){}
    socket=null;
    writes.shutdownNow();web.removeJavascriptInterface("Shell");removeView(web);web.destroy();
  }
}
