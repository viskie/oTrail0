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
  private final ExecutorService writes=Executors.newSingleThreadExecutor();
  private volatile LocalSocket socket;
  private volatile boolean closed;
  private int font;
  TpTerminal(Activity activity,ModuleV1.Host host,int fontSize){
    super(activity);font=fontSize;setOrientation(VERTICAL);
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
        new Thread(()->connect(host),"tp-connect").start();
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
  private void connect(ModuleV1.Host host){
    try(LocalSocket client=TpPty.attach(getContext().getApplicationContext(),host.privateDirectory(),host.moduleDirectory("mod1"))){
      synchronized(this){if(closed)return;socket=client;}
      post(()->{if(!closed){host.keepProcessAlive(true);status.setText("Debian · tap to type");web.evaluateJavascript("refit()",null);}});
      postDelayed(()->{if(!closed)web.evaluateJavascript("refit()",null);},900);
      byte[] buf=new byte[8192];int n;
      while((n=client.getInputStream().read(buf))!=-1){
        String data=Base64.encodeToString(buf,0,n,Base64.NO_WRAP);
        post(()->{if(!closed)web.evaluateJavascript("active.term.write(Uint8Array.from(atob('"+data+"'),c=>c.charCodeAt(0)))",null);});
      }
      message("Shell exited · reopen pane to start");
    }catch(Exception e){message("Terminal · "+e.getMessage());}
    finally{socket=null;}
  }
  private void message(String text){post(()->{if(!closed)status.setText(text);});}
  private void queue(byte[] bytes,int cols,int rows){
    if(closed||socket==null)return;
    try{writes.execute(()->{
      LocalSocket s=socket;if(s==null)return;
      try{DataOutputStream out=new DataOutputStream(s.getOutputStream());
        if(bytes!=null){out.writeByte(1);out.writeInt(bytes.length);out.write(bytes);}
        else{out.writeByte(2);out.writeShort(cols);out.writeShort(rows);}out.flush();
      }catch(IOException e){message("Terminal input disconnected");}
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
    closed=true;if(socket!=null)try{socket.close();}catch(IOException ignored){}
    writes.shutdownNow();web.removeJavascriptInterface("Shell");removeView(web);web.destroy();
  }
}
