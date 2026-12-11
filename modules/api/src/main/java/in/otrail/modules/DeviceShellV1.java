package in.otrail.modules;

import android.content.Context;
import java.io.File;
import java.io.Closeable;

/** One lease per live PTY. The shell manager closes it when the child exits. */
public interface DeviceShellV1 {
  interface Runtime extends Closeable {
    Process android(File cwd, File tty, int rows, int columns, File capsules, int tab) throws Exception;
    String socket();
    File commands();
  }
  Runtime open(Context app, File archive, File workspace) throws Exception;
}
