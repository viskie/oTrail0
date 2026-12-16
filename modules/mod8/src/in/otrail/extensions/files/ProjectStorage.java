package in.otrail.extensions.files;

import android.content.Context;
import android.net.Uri;
import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpATTRS;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Vector;
import org.json.JSONObject;

/**
 * Narrow shared API for the TP project tree. A project reference is versioned JSON and holds only
 * a backend kind, an opaque FILES profile ID and a path or Drive folder ID. Credentials stay in
 * the FILES keystore.
 *
 * <pre>
 * v1: {"v":1,"backend":"local|sftp|drive","profile":"&lt;opaque id&gt;","path":"...","name":"...","rootKey":"..."}
 * </pre>
 */
public final class ProjectStorage {
  public static final int VERSION = 1;
  public static final int MAX_CHILDREN = 500;

  public static final class Child {
    public final String id, name;
    public final boolean directory, googleDocument, symlink;
    public final long bytes, modified;

    Child(String id, String name, boolean directory, boolean googleDocument, boolean symlink,
        long bytes, long modified) {
      this.id = id;
      this.name = name;
      this.directory = directory;
      this.googleDocument = googleDocument;
      this.symlink = symlink;
      this.bytes = bytes;
      this.modified = modified;
    }
  }

  private ProjectStorage() {}

  /** Validate and normalize a project reference. */
  public static JSONObject parse(String raw) throws Exception {
    JSONObject ref = new JSONObject(raw);
    if (ref.optInt("v", 0) != VERSION) throw new IOException("Unsupported project reference");
    String backend = ref.optString("backend");
    if (!"local".equals(backend) && !"sftp".equals(backend) && !"drive".equals(backend))
      throw new IOException("Unsupported project location");
    String path = ref.optString("path");
    if (path.isEmpty()) throw new IOException("Project folder is missing");
    if (!"local".equals(backend) && ref.optString("profile").isEmpty())
      throw new IOException("Project account is missing");
    if (ref.optString("name").isEmpty()) ref.put("name", leafName(backend, path));
    return ref;
  }

  public static String label(JSONObject ref) {
    String name = ref.optString("name", "Project");
    String backend = ref.optString("backend");
    return name + " · " + ("drive".equals(backend) ? "Google Drive"
        : "sftp".equals(backend) ? "SFTP" : "Local");
  }

  private static String leafName(String backend, String path) {
    if ("drive".equals(backend)) return "Drive folder";
    if (path.endsWith("/") && path.length() > 1) path = path.substring(0, path.length() - 1);
    int slash = path.lastIndexOf('/');
    String leaf = slash >= 0 ? path.substring(slash + 1) : path;
    return leaf.isEmpty() ? path : leaf;
  }

  /** List one folder. The container is an absolute path for local/SFTP and a folder ID for Drive. */
  public static List<Child> children(Context context, JSONObject ref, String container)
      throws Exception {
    String backend = ref.getString("backend");
    if ("local".equals(backend)) return localChildren(container);
    if ("drive".equals(backend)) return driveChildren(context, ref, container);
    return sftpChildren(context, ref, container);
  }

  private static List<Child> localChildren(String path) throws Exception {
    File directory = new File(path);
    if (!directory.exists()) throw new IOException("Folder not found: " + path);
    if (!directory.isDirectory()) throw new IOException("Not a folder: " + path);
    File[] files = directory.listFiles();
    if (files == null) throw new IOException("Cannot read folder: " + path);
    List<Child> rows = new ArrayList<>();
    for (File file : files) {
      boolean link = false;
      try {
        link = Files.isSymbolicLink(file.toPath());
      } catch (Exception ignored) {
        // Some volumes do not expose symbolic links.
      }
      boolean dir = file.isDirectory() && !link;
      rows.add(new Child(file.getAbsolutePath(), file.getName(), dir, false, link,
          file.isFile() ? file.length() : 0, file.lastModified()));
    }
    return bounded(rows);
  }

  private static List<Child> sftpChildren(Context context, JSONObject ref, String path)
      throws Exception {
    String profileId = ref.getString("profile");
    JSONObject profile;
    try {
      profile = new RemoteFolders(context).read(profileId);
    } catch (Exception removed) {
      throw new IOException("This SFTP location was removed from FILES. Pick the folder again.");
    }
    if ("google".equals(profile.optString("type")))
      throw new IOException("This project location changed backend. Pick the folder again.");
    final List<Child> rows = new ArrayList<>();
    try {
      RemoteFolders.connect(profile, channel -> {
        SftpATTRS attrs = channel.stat(RemoteFolders.literal(path));
        if (!attrs.isDir()) throw new IOException("Not a folder: " + path);
        Vector<?> listed = channel.ls(RemoteFolders.literal(path));
        for (int i = 0; i < listed.size(); i++) {
          ChannelSftp.LsEntry entry = (ChannelSftp.LsEntry) listed.get(i);
          String name = entry.getFilename();
          if (".".equals(name) || "..".equals(name)) continue;
          SftpATTRS item = entry.getAttrs();
          boolean link = item.isLink();
          boolean dir = item.isDir() && !link;
          String child = path.endsWith("/") ? path + name : path + "/" + name;
          rows.add(new Child(child, name, dir, false, link, dir ? 0 : item.getSize(),
              item.getMTime() * 1000L));
          if (rows.size() >= MAX_CHILDREN) break;
        }
      });
    } catch (RemoteFolders.UnknownKey unknown) {
      throw new IOException("SSH host key is not trusted (" + unknown.fingerprint
          + "). Open FILES, connect to this server and trust the key, then retry.");
    }
    return bounded(rows);
  }

  private static List<Child> driveChildren(Context context, JSONObject ref, String folderId)
      throws Exception {
    String profileId = ref.getString("profile");
    JSONObject profile;
    try {
      profile = new RemoteFolders(context).read(profileId);
    } catch (Exception removed) {
      throw new IOException("This Google Drive account was removed from FILES. Pick the folder again.");
    }
    if (!"google".equals(profile.optString("type")))
      throw new IOException("This project location changed backend. Pick the folder again.");
    List<Child> rows = new ArrayList<>();
    for (GoogleDrive.Entry entry : GoogleDrive.list(profile, folderId)) {
      rows.add(new Child(entry.id, entry.name, entry.directory, entry.googleDocument, false,
          entry.bytes, entry.modified));
      if (rows.size() >= MAX_CHILDREN) break;
    }
    return bounded(rows);
  }

  private static List<Child> bounded(List<Child> rows) {
    Collections.sort(rows, new Comparator<Child>() {
      @Override public int compare(Child left, Child right) {
        int type = Boolean.compare(right.directory, left.directory);
        if (type != 0) return type;
        return left.name.compareToIgnoreCase(right.name);
      }
    });
    if (rows.size() > MAX_CHILDREN) return new ArrayList<>(rows.subList(0, MAX_CHILDREN));
    return rows;
  }

  /** Return the editor URI for a project file. Drive files are read-only. */
  public static Uri fileUri(Context context, JSONObject ref, Child child) throws Exception {
    String backend = ref.getString("backend");
    if ("local".equals(backend)) return Uri.fromFile(new File(child.id));
    if ("sftp".equals(backend)) {
      // Verify the profile still exists before the editor tries to connect.
      try {
        new RemoteFolders(context).read(ref.getString("profile"));
      } catch (Exception removed) {
        throw new IOException("This SFTP location was removed from FILES. Pick the folder again.");
      }
      return EditorStorage.remote(ref.getString("profile"), child.id);
    }
    if (child.googleDocument)
      throw new IOException("Google Docs, Sheets, Slides and shortcuts are not supported here. "
          + "Open them in Google Drive.");
    try {
      new RemoteFolders(context).read(ref.getString("profile"));
    } catch (Exception removed) {
      throw new IOException("This Google Drive account was removed from FILES. Pick the folder again.");
    }
    return EditorStorage.drive(ref.getString("profile"), child.id, child.name);
  }

  public static String size(long bytes) {
    if (bytes < 1024) return bytes + " B";
    String[] units = {"KB", "MB", "GB", "TB"};
    double value = bytes;
    int unit = -1;
    do {
      value /= 1024;
      unit++;
    } while (value >= 1024 && unit < units.length - 1);
    return String.format(Locale.US, value >= 10 ? "%.0f %s" : "%.1f %s", value, units[unit]);
  }
}
