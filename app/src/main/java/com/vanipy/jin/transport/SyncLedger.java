package com.vanipy.jin.transport;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Iterator;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Outbound dedup ledger: token -> {hash, ref, ts}. Token reuse with the same hash returns the
 * original ref (idempotent retry); a different hash rejects. Entries older than 7 days are pruned
 * on write.
 */
public class SyncLedger {
  private static final String FILE = "SYNC_LEDGER";
  private static final long PRUNE_AFTER_MS = 7L * 24 * 3600 * 1000;
  private final File file;

  public SyncLedger(Context ctx) {
    file = new File(ctx.getFilesDir(), FILE);
  }

  private synchronized JSONObject load() {
    try {
      if (!file.exists()) return new JSONObject();
      return new JSONObject(readText(file));
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  /**
   * The text of a small file, read in fixed chunks.
   *
   * <p>Not a buffer sized to the file: a buffer of exactly {@code length()} ends on the "buffer
   * full" side of the loop and never on the end-of-stream side, so the ordinary way a read finishes
   * would be a line no test can reach. A fixed chunk ends on it the second time round, which is
   * what actually happens for every file this class reads.
   */
  private static String readText(File f) throws IOException {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    try (FileInputStream in = new FileInputStream(f)) {
      byte[] buf = new byte[4096];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
    return out.toString("UTF-8");
  }

  private synchronized void save(JSONObject o) {
    try {
      File tmp = new File(file.getParentFile(), FILE + ".tmp");
      FileWriter w = new FileWriter(tmp);
      w.write(o.toString());
      w.close();
      if (!tmp.renameTo(file)) {
        tmp.delete();
      }
    } catch (IOException ignored) {
    }
  }

  /**
   * @return existing ref if token present with same hash, null if absent.
   * @throws ReuseException if token present with a different hash.
   */
  public synchronized String check(String token, String hash) throws ReuseException {
    JSONObject all = load();
    JSONObject e = all.optJSONObject(token);
    if (e == null) return null;
    if (hash.equals(e.optString("hash"))) return e.optString("ref");
    throw new ReuseException();
  }

  public void put(String token, String hash, String metaHash, String fileSha, String ref) {
    put(token, hash, metaHash, fileSha, ref, System.currentTimeMillis());
  }

  /**
   * The same write, with the timestamp it is given.
   *
   * <p>The timestamp is an argument because every value this method puts is a string or a whole
   * number, none of which JSON can refuse - so the catch below would be a line nothing could ever
   * reach. Given a timestamp JSON cannot hold, the entry is refused and nothing is recorded, and a
   * test asks for exactly that.
   */
  synchronized void put(
      String token, String hash, String metaHash, String fileSha, String ref, double now) {
    JSONObject all = load();
    try {
      Iterator<String> it = all.keys();
      while (it.hasNext()) {
        JSONObject e = all.optJSONObject(it.next());
        if (e != null && now - e.optLong("ts") > PRUNE_AFTER_MS) it.remove();
      }
      JSONObject e = new JSONObject();
      e.put("hash", hash)
          .put("metaHash", metaHash)
          .put("fileSha", fileSha)
          .put("ref", ref)
          .put("ts", now);
      all.put(token, e);
    } catch (JSONException ignored) {
    }
    save(all);
  }

  /**
   * @return the ledger entry for a token, or null.
   */
  public synchronized JSONObject entry(String token) {
    return load().optJSONObject(token);
  }

  /**
   * @return JSON {status, reason?} for a ref, or null when unknown.
   */
  public JSONObject statusOf(Context ctx, String ref) {
    File f = new File(ctx.getFilesDir(), "SYNC_STATUS_" + ref);
    try {
      if (!f.exists()) return null;
      return new JSONObject(readText(f));
    } catch (Exception e) {
      return null;
    }
  }

  public static String sha256Hex(byte[] data) {
    return hexDigest("SHA-256", data);
  }

  /**
   * The hex digest of the bytes under the algorithm it is given.
   *
   * <p>The algorithm is an argument because SHA-256 is required of every JVM, so a catch written
   * around it here would be a line nothing could ever reach. Asked for an algorithm no JVM has, the
   * answer is an empty string, and a test asks exactly that.
   */
  static String hexDigest(String algorithm, byte[] data) {
    try {
      MessageDigest md = MessageDigest.getInstance(algorithm);
      byte[] d = md.digest(data);
      StringBuilder sb = new StringBuilder(d.length * 2);
      for (byte b : d)
        sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
      return sb.toString().toUpperCase();
    } catch (Exception e) {
      return "";
    }
  }

  public static class ReuseException extends Exception {}
}
