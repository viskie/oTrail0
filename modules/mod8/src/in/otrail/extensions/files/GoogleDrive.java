package in.otrail.extensions.files;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Google Drive over the REST API. Sign-in uses the installed-app OAuth flow: the browser is
 * opened with a loopback redirect, one request is served on 127.0.0.1, and the refresh token is
 * kept in the encrypted profile so several accounts can be browsed side by side.
 */
final class GoogleDrive {
  private static final String SCOPE = "https://www.googleapis.com/auth/drive";
  private static final String AUTH = "https://accounts.google.com/o/oauth2/v2/auth";
  private static final String TOKEN = "https://oauth2.googleapis.com/token";
  private static final String API = "https://www.googleapis.com/drive/v3";
  private static final String FOLDER = "application/vnd.google-apps.folder";

  static final class Entry {
    final String id, name;
    final boolean directory, googleDocument;
    final long bytes, modified;

    Entry(String id, String name, boolean directory, boolean googleDocument,
        long bytes, long modified) {
      this.id = id;
      this.name = name;
      this.directory = directory;
      this.googleDocument = googleDocument;
      this.bytes = bytes;
      this.modified = modified;
    }
  }

  private GoogleDrive() {}

  /** Sign in in the browser and return a savable profile for one Google account. */
  static JSONObject authorize(Activity activity, String clientId, String clientSecret)
      throws Exception {
    ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
    try {
      String redirect = "http://127.0.0.1:" + server.getLocalPort() + "/";
      String url = AUTH + "?client_id=" + encode(clientId)
          + "&redirect_uri=" + encode(redirect)
          + "&response_type=code&scope=" + encode(SCOPE)
          + "&access_type=offline&prompt=consent";
      activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
      Map<String, String> params = awaitRedirect(server, 300000);
      String failure = params.get("error");
      if (failure != null)
        throw new IOException(failure.equals("access_denied")
            ? "Sign-in was cancelled" : failure);
      String code = params.get("code");
      if (code == null || code.isEmpty()) throw new IOException("No authorization code returned");

      JSONObject tokens = tokenRequest("grant_type=authorization_code"
          + "&code=" + encode(code)
          + "&client_id=" + encode(clientId)
          + "&client_secret=" + encode(clientSecret)
          + "&redirect_uri=" + encode(redirect));
      String refresh = tokens.optString("refresh_token");
      if (refresh.isEmpty())
        throw new IOException("Google did not return a refresh token; remove the app's access in "
            + "the Google account and try again");
      JSONObject profile = new JSONObject()
          .put("type", "google")
          .put("clientId", clientId)
          .put("clientSecret", clientSecret)
          .put("refresh", refresh)
          .put("access", tokens.getString("access_token"))
          .put("expires", System.currentTimeMillis()
              + tokens.optLong("expires_in", 3600) * 1000L);
      profile.put("account", account(profile));
      return profile;
    } finally {
      try {
        server.close();
      } catch (IOException ignored) {
        // Already closed.
      }
    }
  }

  /** Accept loopback connections until the browser delivers the OAuth code. */
  private static Map<String, String> awaitRedirect(ServerSocket server, long timeout)
      throws Exception {
    long deadline = System.currentTimeMillis() + timeout;
    while (true) {
      int remaining = (int) (deadline - System.currentTimeMillis());
      if (remaining <= 0) throw new IOException("Google sign-in timed out");
      server.setSoTimeout(remaining);
      Socket accepted;
      try {
        accepted = server.accept();
      } catch (SocketTimeoutException expired) {
        throw new IOException("Google sign-in timed out");
      }
      try (Socket socket = accepted) {
        BufferedReader reader = new BufferedReader(
            new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        String requestLine = reader.readLine();
        if (requestLine == null || !requestLine.startsWith("GET ")) {
          respond(socket.getOutputStream(), false);
          continue;
        }
        String target = requestLine.substring(4,
            Math.max(4, requestLine.lastIndexOf(" HTTP")));
        int question = target.indexOf('?');
        Map<String, String> params = query(question < 0 ? "" : target.substring(question + 1));
        boolean result = params.containsKey("code") || params.containsKey("error");
        respond(socket.getOutputStream(), result && !params.containsKey("error"));
        if (result) return params;
      }
    }
  }

  private static void respond(OutputStream out, boolean signedIn) throws IOException {
    String body = "<!doctype html><meta name=viewport content=\"width=device-width\">"
        + "<body style=\"background:#0b0e13;color:#f8fafc;font-family:sans-serif;"
        + "padding:2em;text-align:center\"><h2 style=\"color:#00d4ff\">"
        + (signedIn ? "Signed in to Google Drive" : "Sign-in was not completed")
        + "</h2><p>You can close this tab and return to oTraiL.</p>";
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    String head = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n"
        + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n";
    out.write(head.getBytes(StandardCharsets.US_ASCII));
    out.write(bytes);
    out.flush();
  }

  private static Map<String, String> query(String raw) throws Exception {
    Map<String, String> params = new LinkedHashMap<>();
    for (String pair : raw.split("&")) {
      if (pair.isEmpty()) continue;
      int equals = pair.indexOf('=');
      String name = equals < 0 ? pair : pair.substring(0, equals);
      String value = equals < 0 ? "" : pair.substring(equals + 1);
      params.put(Uri.decode(name), Uri.decode(value));
    }
    return params;
  }

  static List<Entry> list(JSONObject profile, String parentId) throws Exception {
    List<Entry> rows = new ArrayList<>();
    String token = token(profile), page = null;
    do {
      String url = API + "/files?q=" + encode("'" + parentId + "' in parents and trashed=false")
          + "&orderBy=" + encode("folder,name")
          + "&pageSize=200&fields="
          + encode("nextPageToken,files(id,name,mimeType,size,modifiedTime)")
          + (page == null ? "" : "&pageToken=" + encode(page));
      JSONObject body = new JSONObject(http(url, "GET", null, token));
      JSONArray files = body.optJSONArray("files");
      if (files != null) {
        for (int i = 0; i < files.length(); i++) {
          JSONObject file = files.getJSONObject(i);
          String mime = file.optString("mimeType");
          rows.add(new Entry(file.getString("id"), file.optString("name", "(unnamed)"),
              FOLDER.equals(mime), mime.startsWith("application/vnd.google-apps."),
              parseSize(file.optString("size")), parseTime(file.optString("modifiedTime"))));
        }
      }
      page = body.optString("nextPageToken", "");
    } while (!page.isEmpty() && rows.size() < 5000);
    return rows;
  }

  static void download(JSONObject profile, String id, OutputStream out) throws Exception {
    if (isGoogleFile(profile, id))
      throw new IOException("Google documents need Drive's export; open them in a browser instead");
    HttpURLConnection connection = open(API + "/files/" + encode(id) + "?alt=media", "GET", null,
        token(profile));
    try {
      int status = connection.getResponseCode();
      if (status >= 400) throw new IOException(errorMessage(connection));
      try (InputStream in = connection.getInputStream()) {
        byte[] buffer = new byte[32768];
        for (int read; (read = in.read(buffer)) > 0; ) out.write(buffer, 0, read);
      }
    } finally {
      connection.disconnect();
    }
  }

  private static boolean isGoogleFile(JSONObject profile, String id) throws Exception {
    JSONObject body = new JSONObject(http(API + "/files/" + encode(id)
        + "?fields=mimeType", "GET", null, token(profile)));
    return body.optString("mimeType").startsWith("application/vnd.google-apps.")
        && !FOLDER.equals(body.optString("mimeType"));
  }

  private static String account(JSONObject profile) throws Exception {
    JSONObject body = new JSONObject(http(API + "/about?fields=user(emailAddress)",
        "GET", null, token(profile)));
    JSONObject user = body.optJSONObject("user");
    String email = user == null ? "" : user.optString("emailAddress");
    return email.isEmpty() ? "Google Drive" : email;
  }

  private static String token(JSONObject profile) throws Exception {
    String access = profile.optString("access");
    if (!access.isEmpty() && System.currentTimeMillis() < profile.optLong("expires") - 60000)
      return access;
    JSONObject tokens = tokenRequest("grant_type=refresh_token"
        + "&refresh_token=" + encode(profile.getString("refresh"))
        + "&client_id=" + encode(profile.getString("clientId"))
        + "&client_secret=" + encode(profile.getString("clientSecret")));
    profile.put("access", tokens.getString("access_token"));
    profile.put("expires", System.currentTimeMillis()
        + tokens.optLong("expires_in", 3600) * 1000L);
    return profile.getString("access");
  }

  private static JSONObject tokenRequest(String body) throws Exception {
    String text = http(TOKEN, "POST", body, null);
    JSONObject tokens = new JSONObject(text);
    if (tokens.has("error"))
      throw new IOException(tokens.optString("error_description", tokens.optString("error")));
    return tokens;
  }

  private static String http(String url, String method, String body, String token)
      throws Exception {
    HttpURLConnection connection = open(url, method, body, token);
    try {
      int status = connection.getResponseCode();
      if (status >= 400) throw new IOException(errorMessage(connection));
      return read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
    } finally {
      connection.disconnect();
    }
  }

  private static HttpURLConnection open(String url, String method, String body, String token)
      throws IOException {
    HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
    connection.setConnectTimeout(20000);
    connection.setReadTimeout(60000);
    connection.setRequestMethod(method);
    connection.setRequestProperty("User-Agent", "oTrail-files/1.1");
    if (token != null && !token.isEmpty())
      connection.setRequestProperty("Authorization", "Bearer " + token);
    if (body != null) {
      connection.setDoOutput(true);
      connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
      try (OutputStream out = connection.getOutputStream()) {
        out.write(body.getBytes(StandardCharsets.UTF_8));
      }
    }
    return connection;
  }

  private static String errorMessage(HttpURLConnection connection) {
    String detail = null;
    try {
      detail = read(connection.getErrorStream());
      JSONObject error = new JSONObject(detail).optJSONObject("error");
      if (error != null) detail = error.optString("message", detail);
    } catch (Exception ignored) {
      // Fall back to the HTTP status.
    }
    return detail == null || detail.isEmpty()
        ? "Google Drive returned HTTP " + code(connection) : detail;
  }

  private static int code(HttpURLConnection connection) {
    try {
      return connection.getResponseCode();
    } catch (IOException ignored) {
      return 0;
    }
  }

  private static String read(InputStream stream) throws IOException {
    if (stream == null) return "";
    StringBuilder text = new StringBuilder();
    try (BufferedReader reader = new BufferedReader(
        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      char[] buffer = new char[8192];
      for (int count; (count = reader.read(buffer)) > 0; ) text.append(buffer, 0, count);
    }
    return text.toString();
  }

  private static long parseSize(String value) {
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException ignored) {
      return 0;
    }
  }

  private static long parseTime(String value) {
    if (value == null || value.length() < 19) return 0;
    SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
    format.setTimeZone(TimeZone.getTimeZone("UTC"));
    try {
      Date date = format.parse(value.substring(0, 19));
      return date == null ? 0 : date.getTime();
    } catch (Exception ignored) {
      return 0;
    }
  }

  private static String encode(String value) throws Exception {
    return URLEncoder.encode(value, "UTF-8");
  }
}
