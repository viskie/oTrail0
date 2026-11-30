package in.otrail.extensions.files;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.jcraft.jsch.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** One encrypted preference per saved endpoint. Pins are checked before SSH password auth. */
final class RemoteFolders {
  final SharedPreferences prefs;
  private static final String KEY = "otrail-files-sftp-v1";
  RemoteFolders(Context context) { prefs = context.getSharedPreferences(KEY, Context.MODE_PRIVATE); }

  private static synchronized java.security.Key key() throws Exception {
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    if (store.containsAlias(KEY)) return store.getKey(KEY, null);
    KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
    generator.init(new KeyGenParameterSpec.Builder(KEY,
        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
    return generator.generateKey();
  }
  void save(String id, JSONObject profile) throws Exception {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key());
    cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
    byte[] bytes = cipher.doFinal(profile.toString().getBytes(StandardCharsets.UTF_8));
    prefs.edit().putString(id, encode(cipher.getIV()) + "." + encode(bytes)).apply();
  }
  JSONObject read(String id) throws Exception {
    String[] fields = prefs.getString(id, "").split("\\.");
    if (fields.length != 2) throw new IOException("Invalid saved folder");
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(fields[0],0)));
    cipher.updateAAD(id.getBytes(StandardCharsets.UTF_8));
    return new JSONObject(new String(cipher.doFinal(Base64.decode(fields[1],0)),StandardCharsets.UTF_8));
  }
  static String encode(byte[] bytes) { return Base64.encodeToString(bytes, Base64.NO_WRAP); }
  static final class UnknownKey extends IOException {
    final String key, fingerprint;
    UnknownKey(HostKey hostKey) throws Exception {
      key = hostKey.getKey();
      fingerprint = "SHA256:" + encode(MessageDigest.getInstance("SHA-256")
          .digest(Base64.decode(key,0))).replace("=","");
    }
  }
  interface Operation { void run(ChannelSftp channel) throws Exception; }
  static void connect(JSONObject profile, Operation action) throws Exception {
    JSch client = new JSch();
    String pin = profile.optString("pin");
    String alias = "files-endpoint";
    if (!pin.isEmpty()) client.getHostKeyRepository().add(new HostKey(alias,Base64.decode(pin,0)),null);
    Session session = client.getSession(profile.getString("user"),profile.getString("host"),profile.getInt("port"));
    session.setHostKeyAlias(alias);
    session.setConfig("StrictHostKeyChecking","yes");
    session.setConfig("PreferredAuthentications","password");
    session.setTimeout(20000);
    if (!pin.isEmpty()) session.setPassword(profile.getString("password"));
    try {
      try { session.connect(15000); }
      catch (JSchException failure) {
        if (pin.isEmpty() && session.getHostKey()!=null) throw new UnknownKey(session.getHostKey());
        throw failure;
      }
      ChannelSftp channel = (ChannelSftp)session.openChannel("sftp");
      channel.connect(15000);
      action.run(channel);
    } finally { session.disconnect(); }
  }
  static String literal(String path) {
    return path.replace("\\","\\\\").replace("*","\\*").replace("?","\\?");
  }
}
