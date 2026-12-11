package in.otrail.modules;

import android.content.Context;
import android.os.Environment;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Startup hook shared by all host and module Debian launchers. */
public final class DebianMounts {
  private DebianMounts() {}
  public static ProcessBuilder launch(Context context, List<String> command) throws IOException {
    String script;
    try (InputStream in = context.getAssets().open("debian-mounts.sh");
         BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
      StringBuilder source = new StringBuilder();
      String line;
      while ((line = reader.readLine()) != null) source.append(line).append('\n');
      script = source.toString();
    }
    File phone = Environment.isExternalStorageManager()
        ? Environment.getExternalStorageDirectory() : context.getExternalFilesDir(null);
    List<String> args = new ArrayList<>(Arrays.asList("/system/bin/sh", "-c", script,
        "debian-mounts", command.get(0), context.getDataDir().getCanonicalPath(),
        phone == null ? "" : phone.getCanonicalPath()));
    args.addAll(command.subList(1, command.size()));
    return new ProcessBuilder(args);
  }
}
