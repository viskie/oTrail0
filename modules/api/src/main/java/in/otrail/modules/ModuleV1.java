package in.otrail.modules;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import java.io.File;

/** Public ABI shared by the APK host and independently downloaded module DEX packages. */
public interface ModuleV1 {
  int API_VERSION=1;
  interface Host {
    default String photoContext(long capturedMs) throws Exception { throw new UnsupportedOperationException(); }
    default void savePhoto(String metadata) throws Exception { throw new UnsupportedOperationException(); }
    default String photos(long stopId) throws Exception { throw new UnsupportedOperationException(); }
    File packageFile();
    File privateDirectory();
    void startTask(String request) throws Exception;
    void cancelTask();
    String taskStatus();

    /** Cross-module access is limited to signed, active modules sharing the app UID. */
    default File moduleDirectory(String id) throws Exception { throw new UnsupportedOperationException(); }
    default String moduleVersion(String id) throws Exception { throw new UnsupportedOperationException(); }
    default void startModuleTask(String id, String request) throws Exception { throw new UnsupportedOperationException(); }
    default String moduleTaskStatus(String id) throws Exception { throw new UnsupportedOperationException(); }
    String toolchains(boolean refresh) throws Exception;
    String selectedToolchain() throws Exception;
    void selectToolchain(String id) throws Exception;
    void installBuiltApk(File file) throws Exception;

    /** Optional diagnostics for modules; old hosts keep these as safe no-ops. */
    default void log(String event, String detail) {}
    default String logs(int limit) { return "[]"; }
    default String crashLog() { return ""; }
    default void clearLogs() {}
    /** Keep the module process alive while its background sessions are running. */
    default void keepProcessAlive(boolean active) {}
    /** Host-provided KB view. Hosts without a KB module throw UnsupportedOperationException. */
    default View keyboard(android.content.Context context,KeyboardV1.Target target) throws Exception {
      throw new UnsupportedOperationException();
    }
  }
  String id();
  View create(Activity activity,Host host) throws Exception;
  /** Return true if the module consumed the back press (for example closing an internal full-screen view). */
  default boolean backPressed() { return false; }
  interface Progress {
    void update(String phase,int percent,String log);
    boolean cancelled();
  }
  default void task(File packageFile,File privateDirectory,String request,Progress progress) throws Exception {
    throw new UnsupportedOperationException("Module has no background tasks");
  }
  default void activityResult(int request,int result,Intent data) {}
  default void permissionResult(int request,String[] permissions,int[] grants) {}
  default void resume() {}
  default void pause() {}
  /** Release views/activity references without ending background work owned by the module. */
  default void detach() {}
  default void close() {}
}
