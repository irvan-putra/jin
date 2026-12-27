package com.vanipy.jin;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Bundle;
import com.vanipy.jin.transport.GrantsStore;
import com.vanipy.jin.transport.JinProvider;
import com.vanipy.jin.transport.TransportContract;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowBinder;

/** Auth-boundary tests for the cross-app transport provider (contract v1). */
@RunWith(RobolectricTestRunner.class)
public class TransportProviderTest {
  private static final int UID = 10123;
  private static final String PKG = "com.fake.caller";
  // Throwaway self-signed cert generated for these tests (public, signs nothing).
  private static final String TEST_CERT_PEM =
      "-----BEGIN CERTIFICATE-----\n"
          + "MIIDGzCCAgOgAwIBAgIUcqiZKEB8Nreii7kje5iGlXku66IwDQYJKoZIhvcNAQEL\n"
          + "BQAwHTEbMBkGA1UEAwwSamluLXRyYW5zcG9ydC10ZXN0MB4XDTI2MTExOTAyMzI1\n"
          + "OVoXDTM2MTExNjAyMzI1OVowHTEbMBkGA1UEAwwSamluLXRyYW5zcG9ydC10ZXN0\n"
          + "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAyx8bPOlPhAmhE1+olFVy\n"
          + "cLgqmoGEHUfS7HNFQjIbZ9reYnnCs1SmvpoSsEa5+PkEq+C1aUoi66lxZh8d9Dhe\n"
          + "bYFxVbCOnmfRRhUT6IQ2Qp7Meg2xgC2Mi3ky6D5cil/VYSsp45otPvSJ25ZmVj83\n"
          + "Cn4LQKF7FnloqKVY95duLRevceDM/mp/WhiRkY10Cmd/RXFBQHim6VaaU3/ZmQTe\n"
          + "4gBC4GMERaTlxdRMHfjPO1VJqD/PTFvX4P3zPCJl0yRHg4e9igxDtU0ag7P80mcF\n"
          + "tauxQuY98feomOvUKBfGIyTKMmzwplfAQwfhT6GRizXvHNb+2d/FBsSHF4B/lBA8\n"
          + "3QIDAQABo1MwUTAdBgNVHQ4EFgQUm2e5nchX1BYy5dbm80SLkQhsPx0wHwYDVR0j\n"
          + "BBgwFoAUm2e5nchX1BYy5dbm80SLkQhsPx0wDwYDVR0TAQH/BAUwAwEB/zANBgkq\n"
          + "hkiG9w0BAQsFAAOCAQEAxS7hrgzeC3+AQ6ksWNjCKjri8dA6GGjWRyLoI6EOiVMf\n"
          + "Rzov3ghpJzI1Vnk0IIhVTfLNDorigJBJJhP2ozDP+N0MyG5CQCrUJW2e96amKfJQ\n"
          + "WT2oGO4Zvj2XVRdkzvjx+H1o7weRUoYLFbZXfQv+4WK2kDnwzQZqfSMClDJtVB78\n"
          + "cwwFQTT46BhWiL8ilmLzKiCbuIT3nmNfxHDYKdbG/MwxRZVswtAIK5C+Ohkk3dDX\n"
          + "qbctPdDkCY+FsS8/fDz6R05V18iKl/BF1SaE6JA5Bob4mM28sHugPoWYy7G7PzHc\n"
          + "/TeDdmGJUOS47mAp51pJZbhXCpByB8knRoFdiMpw0Q==\n"
          + "-----END CERTIFICATE-----\n";
  private static String CERT_A; // sha256 of TEST_CERT_PEM bytes, set in setUp
  private static final String CERT_B =
      "FCDE2B2EDBA56BF408601FB721FE9B5C338D10EE429EA04FAE5511B68FBF8FB9"; // not the callers cert

  private JinProvider provider;
  private GrantsStore grants;

  private static byte[] testCertBytes() {
    try {
      java.security.cert.CertificateFactory cf =
          java.security.cert.CertificateFactory.getInstance("X.509");
      java.security.cert.Certificate c =
          cf.generateCertificate(new java.io.ByteArrayInputStream(TEST_CERT_PEM.getBytes("UTF-8")));
      return c.getEncoded();
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private static PackageInfo pkgInfo(String pkg, byte[] sigBytes) {
    PackageInfo pi = new PackageInfo();
    pi.packageName = pkg;
    Signature sig = new Signature(sigBytes);
    pi.signatures = new Signature[] {sig};
    // Robolectric does not derive signingInfo from legacy signatures, so
    // populate the API-28+ field the provider actually reads.
    try {
      Class<?> sd = Class.forName("android.content.pm.SigningDetails");
      java.lang.reflect.Constructor<?> dc =
          sd.getDeclaredConstructor(Signature[].class, Integer.TYPE);
      dc.setAccessible(true);
      Object details = dc.newInstance(new Signature[] {sig}, 3);
      Class<?> si = Class.forName("android.content.pm.SigningInfo");
      java.lang.reflect.Constructor<?> ic = si.getDeclaredConstructor(sd);
      ic.setAccessible(true);
      pi.signingInfo = (android.content.pm.SigningInfo) ic.newInstance(details);
    } catch (Exception e) {
      throw new RuntimeException("test fixture: signingInfo injection failed", e);
    }
    return pi;
  }

  @Before
  public void setUp() {
    provider = Robolectric.buildContentProvider(JinProvider.class).create().get();
    android.content.Context ctx = RuntimeEnvironment.getApplication();
    grants = new GrantsStore(ctx);
    ctx.getSharedPreferences("transport_grants", 0).edit().clear().commit();
    ctx.getSharedPreferences("transport_stage", 0).edit().clear().commit();
    for (String n : new String[] {"SYNC_ALIVE", "SYNC_LEDGER"}) {
      new java.io.File(ctx.getFilesDir(), n).delete();
    }
    for (String n : ctx.getFilesDir().list()) {
      if (n.startsWith("SYNC_REQ_") || n.startsWith("SYNC_RESP_"))
        new java.io.File(ctx.getFilesDir(), n).delete();
    }
    java.io.File sd = new java.io.File(ctx.getFilesDir(), "stage");
    if (sd.isDirectory()) for (java.io.File f : sd.listFiles()) f.delete();
    ShadowBinder.setCallingUid(UID);
    PackageManager pm = ctx.getPackageManager();
    byte[] certBytes = testCertBytes();
    CERT_A = com.vanipy.jin.transport.SyncLedger.sha256Hex(certBytes);
    shadowOf(pm).installPackage(pkgInfo(PKG, certBytes));
    shadowOf(pm).setPackagesForUid(UID, PKG);
  }

  private static Bundle call(JinProvider p, String m, String arg, Bundle ex) {
    return p.call(m, arg, ex);
  }

  @Test
  public void unknownAppGetsOnlyCapabilities() {
    Bundle caps = call(provider, TransportContract.M_CAPABILITIES, null, null);
    assertTrue(caps.getBoolean(TransportContract.K_OK));
    assertFalse(caps.getBoolean(TransportContract.K_GRANTED));
    assertEquals(TransportContract.VERSION, caps.getInt(TransportContract.K_CONTRACT_VERSION));
    for (String m :
        new String[] {
          TransportContract.M_STAGE,
          TransportContract.M_COMMIT,
          TransportContract.M_POLL,
          TransportContract.M_LIST_CHATS,
          TransportContract.M_STATUS
        }) {
      Bundle r = call(provider, m, "sometoken123", null);
      assertFalse(m, r.getBoolean(TransportContract.K_OK));
      assertEquals(m, TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
    }
    // seen, not authority: the app is recorded for the owner UI
    assertEquals(1, grants.seenApps().size());
    assertEquals(PKG, grants.seenApps().get(0).pkg);
  }

  @Test
  public void sharedUidFailsClosed() {
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
        .setPackagesForUid(UID, PKG, "com.other.app");
    grants.setEnabled(PKG, CERT_A, true, "/x");
    Bundle r = call(provider, TransportContract.M_CAPABILITIES, null, null);
    assertFalse(r.getBoolean(TransportContract.K_OK));
    assertEquals(TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void wrongCertNeverMatchesGrant() {
    grants.setEnabled(PKG, CERT_B, true, "/x"); // pinned cert differs from caller's
    Bundle r = call(provider, TransportContract.M_STAGE, "sometoken123", null);
    assertEquals(TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
    // capabilities answers but reports not granted
    Bundle caps = call(provider, TransportContract.M_CAPABILITIES, null, null);
    assertTrue(caps.getBoolean(TransportContract.K_OK));
    assertFalse(caps.getBoolean(TransportContract.K_GRANTED));
  }

  @Test
  public void grantedAppFlowAndChatScope() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    Bundle caps = call(provider, TransportContract.M_CAPABILITIES, null, null);
    assertTrue(caps.getBoolean(TransportContract.K_GRANTED));
    assertEquals("/x", caps.getString(TransportContract.K_PREFIX));

    // stage needs a sane token
    Bundle bad = call(provider, TransportContract.M_STAGE, "no", null);
    assertEquals(TransportContract.E_BAD_TOKEN, bad.getString(TransportContract.K_ERROR));
    Bundle st = call(provider, TransportContract.M_STAGE, "tok_abc123", null);
    assertTrue(st.getBoolean(TransportContract.K_OK));
    assertTrue(st.getString(TransportContract.K_URI).endsWith("/stage/tok_abc123"));

    // commit without send scope on the chat -> refused
    String handle = "aGFuZGxl"; // opaque in this test
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"" + handle + "\",\"text\":\"hi\",\"ts\":" + System.currentTimeMillis() + "}");
    Bundle c = call(provider, TransportContract.M_COMMIT, "tok_abc123", meta);
    assertEquals(TransportContract.E_CHAT_NOT_GRANTED, c.getString(TransportContract.K_ERROR));

    // recv scope alone does not authorize sending
    grants.setChatScope(PKG, handle, "recv", true);
    c = call(provider, TransportContract.M_COMMIT, "tok_abc123", meta);
    assertEquals(TransportContract.E_CHAT_NOT_GRANTED, c.getString(TransportContract.K_ERROR));

    // send scope granted -> request is accepted to the bridge, and with the
    // bot down it fails visibly BOT_NOT_RUNNING (no silent queue)
    grants.setChatScope(PKG, handle, "send", true);
    c = call(provider, TransportContract.M_COMMIT, "tok_abc123", meta);
    assertEquals(TransportContract.E_BOT_NOT_RUNNING, c.getString(TransportContract.K_ERROR));
    assertTrue(
        new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_REQ_tok_abc123")
            .exists());
  }

  @Test
  public void futureTimestampRejected() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\""
            + handle
            + "\",\"text\":\"hi\",\"ts\":"
            + (System.currentTimeMillis() + 3600_000)
            + "}");
    Bundle c = call(provider, TransportContract.M_COMMIT, "tok_future1", meta);
    assertEquals(TransportContract.E_FUTURE_TS, c.getString(TransportContract.K_ERROR));
  }

  /** Watches for one SYNC_REQ_* and answers it with the canned payload. */
  @Test
  public void concurrentSameTokenCommitSendsOnce() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    botAlive();
    // answers EVERY bridge request it sees and counts them: an
    // unserialized duplicate would answer twice
    final java.util.concurrent.atomic.AtomicInteger answered =
        new java.util.concurrent.atomic.AtomicInteger();
    final java.io.File dir = RuntimeEnvironment.getApplication().getFilesDir();
    final java.util.Set<String> seenReqs =
        java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    Thread responder =
        new Thread(
            () -> {
              long deadline = System.currentTimeMillis() + 8000;
              while (System.currentTimeMillis() < deadline && answered.get() == 0) {
                String[] names = dir.list();
                if (names != null)
                  for (String n : names) {
                    if (!n.startsWith("SYNC_REQ_") || n.endsWith(".tmp") || !seenReqs.add(n))
                      continue;
                    answered.incrementAndGet();
                    new java.io.File(dir, n).delete();
                    try {
                      java.io.File tmp = new java.io.File(dir, "SYNC_RESP_tok_race.tmp");
                      java.io.FileWriter w = new java.io.FileWriter(tmp);
                      w.write("{\"ok\":true,\"ref\":\"m82\"}");
                      w.close();
                      tmp.renameTo(new java.io.File(dir, "SYNC_RESP_tok_race"));
                    } catch (Exception ignored) {
                    }
                  }
                try {
                  Thread.sleep(20);
                } catch (InterruptedException ie) {
                  return;
                }
              }
            });
    responder.setDaemon(true);
    responder.start();
    call(provider, TransportContract.M_STAGE, "tok_race", null);
    final long ts = System.currentTimeMillis();
    java.util.concurrent.Callable<Bundle> commit =
        () -> {
          Bundle meta = new Bundle();
          meta.putString(
              TransportContract.K_META,
              "{\"chat\":\"" + handle + "\",\"text\":\"hi\",\"ts\":" + ts + "}");
          return call(provider, TransportContract.M_COMMIT, "tok_race", meta);
        };
    java.util.concurrent.ExecutorService pool =
        java.util.concurrent.Executors.newFixedThreadPool(2);
    java.util.concurrent.Future<Bundle> fa = pool.submit(commit);
    java.util.concurrent.Future<Bundle> fb = pool.submit(commit);
    Bundle ra = fa.get(10, java.util.concurrent.TimeUnit.SECONDS);
    Bundle rb = fb.get(10, java.util.concurrent.TimeUnit.SECONDS);
    pool.shutdown();
    // both callers must get the same ref, and the bridge must have
    // been asked exactly once (the loser found the ledger entry)
    assertEquals("m82", ra.getString(TransportContract.K_REF));
    assertEquals("m82", rb.getString(TransportContract.K_REF));
    assertEquals(1, answered.get());
    assertEquals(0, dir.list((d, n) -> n.startsWith("SYNC_REQ_")).length);
  }

  private Thread respondOnce(final String respJson) {
    final java.io.File dir = RuntimeEnvironment.getApplication().getFilesDir();
    Thread t =
        new Thread(
            new Runnable() {
              @Override
              public void run() {
                long deadline = System.currentTimeMillis() + 8000;
                while (System.currentTimeMillis() < deadline) {
                  String[] names = dir.list();
                  if (names != null) {
                    for (String n : names) {
                      // A request is written as SYNC_REQ_<id>.tmp and renamed when it is whole; a
                      // responder that takes the .tmp answers a half-written request and the real one
                      // never arrives (it flaked the error-passthrough test on the emulator, 27 Dec 2026).
                      if (!n.startsWith("SYNC_REQ_") || n.endsWith(".tmp")) continue;
                      String id = n.substring("SYNC_REQ_".length());
                      new java.io.File(dir, n).delete();
                      try {
                        java.io.File tmp = new java.io.File(dir, "SYNC_RESP_" + id + ".tmp");
                        java.io.FileWriter w = new java.io.FileWriter(tmp);
                        w.write(respJson);
                        w.close();
                        tmp.renameTo(new java.io.File(dir, "SYNC_RESP_" + id));
                      } catch (Exception ignored) {
                      }
                      return;
                    }
                  }
                  try {
                    Thread.sleep(50);
                  } catch (InterruptedException ie) {
                    return;
                  }
                }
              }
            });
    t.setDaemon(true);
    t.start();
    return t;
  }

  private void botAlive() throws Exception {
    java.io.File f =
        new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_ALIVE");
    java.io.FileWriter w = new java.io.FileWriter(f);
    w.write("1");
    w.close();
  }

  @Test
  public void bridgePropagatesPythonError() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    respondOnce("{\"ok\":false,\"error\":\"NOT_AUTHORIZED\"}");
    Bundle r = call(provider, TransportContract.M_POLL, "0", null);
    assertFalse(r.getBoolean(TransportContract.K_OK));
    // an error must never masquerade as an empty page with a reset cursor
    assertEquals(TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void bridgePassesGapThrough() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    respondOnce(
        "{\"ok\":true,\"items\":\"[]\",\"cursor\":\"41\",\"gap\":true,\"first_available\":\"40\"}");
    Bundle r = call(provider, TransportContract.M_POLL, "10", null);
    assertTrue(r.getBoolean(TransportContract.K_OK));
    assertEquals("41", r.getString(TransportContract.K_CURSOR));
    assertTrue(r.getBoolean(TransportContract.K_GAP));
    assertEquals("40", r.getString(TransportContract.K_FIRST_AVAILABLE));
  }

  private java.io.File stageFile(String token, String suffix, byte[] data) throws Exception {
    java.io.File dir = new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "stage");
    dir.mkdirs();
    java.io.File f = new java.io.File(dir, token + suffix);
    java.io.FileOutputStream o = new java.io.FileOutputStream(f);
    if (data != null) o.write(data);
    o.close();
    return f;
  }

  private Bundle commitWithFileMeta(String token, String handle) {
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\""
            + handle
            + "\",\"text\":\"\",\"filename\":\"x.bin\",\"mime\":\"application/octet-stream\",\"ts\":"
            + System.currentTimeMillis()
            + "}");
    return call(provider, TransportContract.M_COMMIT, token, meta);
  }

  private void assertReqHasFullFile(String token, int len) throws Exception {
    java.io.File dir = RuntimeEnvironment.getApplication().getFilesDir();
    java.io.File req = new java.io.File(dir, "SYNC_REQ_" + token);
    assertTrue(req.exists());
    byte[] raw = new byte[(int) req.length()];
    java.io.FileInputStream in = new java.io.FileInputStream(req);
    int off = 0, n;
    while (off < raw.length && (n = in.read(raw, off, raw.length - off)) > 0) off += n;
    in.close();
    String reqJson = new String(raw, 0, off, "UTF-8");
    assertTrue(reqJson, reqJson.contains("\"file\":\"" + token + ".bin\""));
    java.io.File bin = new java.io.File(dir, "stage/" + token + ".bin");
    assertTrue(bin.exists());
    assertEquals(len, bin.length());
  }

  @Test
  public void commitAttachesCompletedStage() throws Exception {
    // a finished drain (part + done marker) is consumed fully
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_stream1", null);
    byte[] payload = new byte[100000];
    java.util.Arrays.fill(payload, (byte) 7);
    stageFile("tok_stream1", ".part", payload);
    stageFile("tok_stream1", ".done", null);
    Bundle c = commitWithFileMeta("tok_stream1", handle);
    assertEquals(TransportContract.E_BOT_NOT_RUNNING, c.getString(TransportContract.K_ERROR));
    assertReqHasFullFile("tok_stream1", payload.length);
  }

  @Test
  public void commitAwaitsLateDrainEof() throws Exception {
    // part exists but the drain has not signalled EOF yet: commit waits
    // (bounded) for the marker instead of hashing truncated bytes
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_stream2", null);
    final byte[] payload = new byte[100000];
    java.util.Arrays.fill(payload, (byte) 9);
    stageFile("tok_stream2", ".part", payload);
    final Bundle[] holder = new Bundle[1];
    Thread t =
        new Thread(
            new Runnable() {
              @Override
              public void run() {
                holder[0] = commitWithFileMeta("tok_stream2", handle);
              }
            });
    t.start();
    Thread.sleep(400);
    assertTrue("commit must still be waiting for drain EOF", t.isAlive());
    stageFile("tok_stream2", ".done", null);
    t.join(6000);
    assertFalse(t.isAlive());
    assertEquals(
        TransportContract.E_BOT_NOT_RUNNING, holder[0].getString(TransportContract.K_ERROR));
    assertReqHasFullFile("tok_stream2", payload.length);
  }

  @Test
  public void commitAbortsWhenDrainNeverFinishes() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_stream3", null);
    stageFile("tok_stream3", ".part", new byte[10]);
    long t0 = System.currentTimeMillis();
    Bundle c = commitWithFileMeta("tok_stream3", handle);
    assertEquals(TransportContract.E_STAGE_INCOMPLETE, c.getString(TransportContract.K_ERROR));
    assertTrue("bounded wait", System.currentTimeMillis() - t0 < 7000);
    assertFalse(
        new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_REQ_tok_stream3")
            .exists());
  }

  @Test
  public void commitWithoutStreamedFileFailsVisibly() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_nofile1", null);
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\""
            + handle
            + "\",\"filename\":\"x.bin\",\"ts\":"
            + System.currentTimeMillis()
            + "}");
    Bundle c = call(provider, TransportContract.M_COMMIT, "tok_nofile1", meta);
    assertEquals(TransportContract.E_STAGE_INCOMPLETE, c.getString(TransportContract.K_ERROR));
  }

  private Bundle commitOk(
      String token, String handle, String text, boolean withFile, byte[] payload) throws Exception {
    call(provider, TransportContract.M_STAGE, token, null);
    if (withFile) {
      stageFile(token, ".part", payload);
      stageFile(token, ".done", null);
    }
    Bundle meta = new Bundle();
    String m =
        "{\"chat\":\""
            + handle
            + "\",\"text\":\""
            + text
            + "\""
            + (withFile ? ",\"filename\":\"x.bin\",\"mime\":\"application/octet-stream\"" : "")
            + ",\"ts\":"
            + System.currentTimeMillis()
            + "}";
    meta.putString(TransportContract.K_META, m);
    return call(provider, TransportContract.M_COMMIT, token, meta);
  }

  @Test
  public void retryReturnsOriginalRefWithoutResending() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    botAlive();
    respondOnce("{\"ok\":true,\"ref\":\"m77\"}");
    byte[] payload = new byte[5000];
    java.util.Arrays.fill(payload, (byte) 3);
    Bundle c1 = commitOk("tok_retry1", handle, "hi", true, payload);
    assertTrue(c1.getBoolean(TransportContract.K_OK));
    assertEquals("m77", c1.getString(TransportContract.K_REF));
    // lost response: the caller retries the same token + same meta
    Bundle c2 = commitOk("tok_retry1", handle, "hi", true, payload);
    assertTrue(c2.getBoolean(TransportContract.K_OK));
    assertEquals("m77", c2.getString(TransportContract.K_REF));
    // and nothing was handed to the runtime a second time
    java.io.File dir = RuntimeEnvironment.getApplication().getFilesDir();
    for (String n : dir.list()) assertFalse(n, n.startsWith("SYNC_REQ_"));
  }

  @Test
  public void retryWithDifferentBodyRejected() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    botAlive();
    respondOnce("{\"ok\":true,\"ref\":\"m78\"}");
    Bundle c1 = commitOk("tok_retry2", handle, "hi", false, null);
    assertTrue(c1.getBoolean(TransportContract.K_OK));
    Bundle c2 = commitOk("tok_retry2", handle, "CHANGED", false, null);
    assertEquals(TransportContract.E_TOKEN_REUSED, c2.getString(TransportContract.K_ERROR));
  }

  @Test
  public void textOnlyRetryStaysIdempotent() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    botAlive();
    respondOnce("{\"ok\":true,\"ref\":\"m79\"}");
    commitOk("tok_retry3", handle, "hi", false, null);
    Bundle c2 = commitOk("tok_retry3", handle, "hi", false, null);
    assertEquals("m79", c2.getString(TransportContract.K_REF));
  }

  @Test
  public void fileRetryAfterBytesSweptSaysExpired() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    botAlive();
    respondOnce("{\"ok\":true,\"ref\":\"m80\"}");
    byte[] payload = new byte[100];
    commitOk("tok_retry4", handle, "hi", true, payload);
    // simulate the stage-TTL sweep removing the retained bytes, then a
    // bare commit-only retry (the caller re-sends nothing)
    new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "stage/tok_retry4.bin")
        .delete();
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\""
            + handle
            + "\",\"text\":\"hi\",\"filename\":\"x.bin\",\"mime\":\"application/octet-stream\",\"ts\":"
            + System.currentTimeMillis()
            + "}");
    Bundle c2 = call(provider, TransportContract.M_COMMIT, "tok_retry4", meta);
    assertEquals(TransportContract.E_EXPIRED, c2.getString(TransportContract.K_ERROR));
    // recovery is same-token re-stage with identical bytes: ref returns,
    // and provably no second send leaves the provider (no new SYNC_REQ)
    Bundle c3 = commitOk("tok_retry4", handle, "hi", true, payload);
    assertEquals("m80", c3.getString(TransportContract.K_REF));
    // a verified re-stage is consumed: a later bare retry must not find it
    java.io.File sd = new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "stage");
    assertFalse(new java.io.File(sd, "tok_retry4.part").exists());
    assertFalse(new java.io.File(sd, "tok_retry4.done").exists());
    long deadline = System.currentTimeMillis() + 1000;
    while (System.currentTimeMillis() < deadline) {
      if (RuntimeEnvironment.getApplication()
              .getFilesDir()
              .list((d, n) -> n.startsWith("SYNC_REQ_"))
              .length
          == 0) break;
      Thread.sleep(20);
    }
    assertEquals(
        0,
        RuntimeEnvironment.getApplication()
            .getFilesDir()
            .list((d, n) -> n.startsWith("SYNC_REQ_"))
            .length);
  }

  @Test
  public void restagedDifferentBytesAfterSweepRejected() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    botAlive();
    respondOnce("{\"ok\":true,\"ref\":\"m81\"}");
    byte[] payload = new byte[4000];
    java.util.Arrays.fill(payload, (byte) 5);
    Bundle c1 = commitOk("tok_retry5", handle, "hi", true, payload);
    assertTrue(c1.getBoolean(TransportContract.K_OK));
    new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "stage/tok_retry5.bin")
        .delete();
    // same token, same metadata, but re-staged bytes differ: fail closed
    byte[] other = new byte[4000];
    java.util.Arrays.fill(other, (byte) 9);
    Bundle c2 = commitOk("tok_retry5", handle, "hi", true, other);
    assertEquals(TransportContract.E_TOKEN_REUSED, c2.getString(TransportContract.K_ERROR));
  }

  @Test
  public void unknownMethodRejected() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    Bundle r = call(provider, "exec", null, null);
    assertEquals(TransportContract.E_UNKNOWN_METHOD, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void theAppsOwnUidIsNotACaller() {
    ShadowBinder.setCallingUid(android.os.Process.myUid());

    Bundle r = call(provider, TransportContract.M_CAPABILITIES, null, null);

    assertFalse(
        "internal code does not come through the provider", r.getBoolean(TransportContract.K_OK));
    assertEquals(TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aPackageWhoseCertificateCannotBeReadIsNotACaller() {
    // The uid maps to a package the system has no record of, so no certificate can be read: the
    // provider fails closed rather than treating "no certificate" as "no pin to check".
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
        .setPackagesForUid(UID, "com.unsigned.app");

    Bundle r = call(provider, TransportContract.M_CAPABILITIES, null, null);

    assertFalse(r.getBoolean(TransportContract.K_OK));
    assertEquals(TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void capabilitiesCarriesThePrefixOnceThereIsAGrant() {
    grants.setEnabled(PKG, CERT_A, true, "/x");

    Bundle r = call(provider, TransportContract.M_CAPABILITIES, null, null);

    assertTrue(r.getBoolean(TransportContract.K_OK));
    assertTrue("granted", r.getBoolean(TransportContract.K_GRANTED));
    assertEquals(
        "and with the prefix the owner set", "/x", r.getString(TransportContract.K_PREFIX));
  }

  @Test
  public void statusNeedsARefAndOneTheLedgerKnows() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");

    assertEquals(
        "no ref at all",
        TransportContract.E_MALFORMED,
        call(provider, TransportContract.M_STATUS, null, null)
            .getString(TransportContract.K_ERROR));
    assertEquals(
        "a ref the ledger does not know",
        TransportContract.E_MALFORMED,
        call(provider, TransportContract.M_STATUS, "nosuchref", null)
            .getString(TransportContract.K_ERROR));

    java.io.File dir = RuntimeEnvironment.getApplication().getFilesDir();
    java.io.FileWriter w = new java.io.FileWriter(new java.io.File(dir, "SYNC_STATUS_ref-9"));
    w.write("{\"status\":\"delivered\",\"reason\":\"\"}");
    w.close();

    Bundle r = call(provider, TransportContract.M_STATUS, "ref-9", null);
    assertTrue("a ref the ledger knows", r.getBoolean(TransportContract.K_OK));
    assertEquals("delivered", r.getString(TransportContract.K_STATUS));
  }

  @Test
  public void aStageTokenMustLookLikeAToken() {
    grants.setEnabled(PKG, CERT_A, true, "/x");

    assertEquals(
        TransportContract.E_BAD_TOKEN,
        call(provider, TransportContract.M_STAGE, "bad token!", null)
            .getString(TransportContract.K_ERROR));
    assertEquals(
        TransportContract.E_BAD_TOKEN,
        call(provider, TransportContract.M_CANCEL, "bad token!", null)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void commitRefusesATokenThatIsNotAToken() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    Bundle meta = new Bundle();
    meta.putString(TransportContract.K_META, "{\"chat\":\"chat-1\",\"text\":\"hi\"}");

    assertEquals(
        TransportContract.E_BAD_TOKEN,
        call(provider, TransportContract.M_COMMIT, "bad token!", meta)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void commitNeedsMetadataItCanRead() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    call(provider, TransportContract.M_STAGE, "tok_meta1", null);

    assertEquals(
        "no extras at all",
        TransportContract.E_MALFORMED,
        call(provider, TransportContract.M_COMMIT, "tok_meta1", null)
            .getString(TransportContract.K_ERROR));
    assertEquals(
        "extras with no metadata in them",
        TransportContract.E_MALFORMED,
        call(provider, TransportContract.M_COMMIT, "tok_meta1", new Bundle())
            .getString(TransportContract.K_ERROR));
    Bundle bad = new Bundle();
    bad.putString(TransportContract.K_META, "not json");
    assertEquals(
        "metadata that is not JSON",
        TransportContract.E_MALFORMED,
        call(provider, TransportContract.M_COMMIT, "tok_meta1", bad)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void aTimestampFromTheFutureIsRefused() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    grants.setChatScope(PKG, "chat-1", "send", true);
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"chat-1\",\"text\":\"hi\",\"ts\":"
            + (System.currentTimeMillis() + TransportContract.MAX_FUTURE_SKEW_MS + 60000)
            + "}");

    assertEquals(
        TransportContract.E_FUTURE_TS,
        call(provider, TransportContract.M_COMMIT, "tok_future1", meta)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void aChatWithoutASendGrantIsRefused() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"chat-1\",\"text\":\"hi\",\"ts\":" + System.currentTimeMillis() + "}");

    assertEquals(
        TransportContract.E_CHAT_NOT_GRANTED,
        call(provider, TransportContract.M_COMMIT, "tok_chat1", meta)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void anExpiredStagingTokenIsRefusedAtCommit() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    grants.setChatScope(PKG, "chat-1", "send", true);
    call(provider, TransportContract.M_STAGE, "tok_exp1", null);
    // Age the staging stamp past the token's life, with the partial upload still on disk.
    RuntimeEnvironment.getApplication()
        .getSharedPreferences("transport_stage", 0)
        .edit()
        .putLong("ts.tok_exp1", 1L)
        .commit();
    stageFile("tok_exp1", ".part", new byte[] {1, 2});
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"chat-1\",\"text\":\"hi\",\"ts\":" + System.currentTimeMillis() + "}");

    assertEquals(
        TransportContract.E_BAD_TOKEN,
        call(provider, TransportContract.M_COMMIT, "tok_exp1", meta)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void anUploadOverTheLimitIsRefusedAndDropped() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    grants.setChatScope(PKG, "chat-1", "send", true);
    call(provider, TransportContract.M_STAGE, "tok_big1", null);
    java.io.File part = stageFile("tok_big1", ".part", new byte[] {1});
    stageFile("tok_big1", ".overflow", null);
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"chat-1\",\"text\":\"hi\",\"ts\":" + System.currentTimeMillis() + "}");

    assertEquals(
        TransportContract.E_FILE_TOO_LARGE,
        call(provider, TransportContract.M_COMMIT, "tok_big1", meta)
            .getString(TransportContract.K_ERROR));
    assertFalse("the oversized upload is gone", part.exists());
  }

  @Test
  public void aFileThatWasAnnouncedButNeverArrivedIsIncomplete() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    grants.setChatScope(PKG, "chat-1", "send", true);
    call(provider, TransportContract.M_STAGE, "tok_nofile1", null);
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"chat-1\",\"text\":\"hi\",\"filename\":\"x.bin\",\"mime\":\"application/octet-stream\",\"ts\":"
            + System.currentTimeMillis()
            + "}");

    assertEquals(
        TransportContract.E_STAGE_INCOMPLETE,
        call(provider, TransportContract.M_COMMIT, "tok_nofile1", meta)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void aBridgeCallWithNoBotRunningSaysSo() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_ALIVE").delete();

    assertEquals(
        TransportContract.E_BOT_NOT_RUNNING,
        call(provider, TransportContract.M_LIST_CHATS, null, null)
            .getString(TransportContract.K_ERROR));
  }

  @Test
  public void aBridgeCallPassesTheRuntimesErrorThrough() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    Thread responder = respondOnce("{\"ok\":false,\"error\":\"E_RELAY_DOWN\"}");

    Bundle r = call(provider, TransportContract.M_POLL, "cursor-1", null);

    responder.join(3000);
    assertFalse("an error is never an empty result", r.getBoolean(TransportContract.K_OK));
    assertEquals("E_RELAY_DOWN", r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aBridgeCallCarriesItemsCursorAndTheGapItWasToldAbout() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    Thread responder =
        respondOnce(
            "{\"ok\":true,\"items\":\"[1,2]\",\"cursor\":\"c2\",\"gap\":true,\"first_available\":\"40\"}");

    Bundle r = call(provider, TransportContract.M_LIST_CHATS, null, null);

    responder.join(3000);
    assertTrue(r.getBoolean(TransportContract.K_OK));
    assertEquals("[1,2]", r.getString(TransportContract.K_ITEMS));
    assertEquals("c2", r.getString(TransportContract.K_CURSOR));
    assertTrue("the gap is reported", r.getBoolean(TransportContract.K_GAP));
    assertEquals("40", r.getString(TransportContract.K_FIRST_AVAILABLE));
  }

  @Test
  public void theCursorStubsAnswerNothing() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    android.net.Uri uri =
        android.net.Uri.parse("content://" + TransportContract.AUTHORITY + "/stage/x");

    assertEquals(null, provider.getType(uri));
    assertEquals(null, provider.query(uri, null, null, null, null));
    assertEquals(null, provider.insert(uri, new android.content.ContentValues()));
    assertEquals(0, provider.delete(uri, null, null));
    assertEquals(0, provider.update(uri, new android.content.ContentValues(), null, null));
  }

  @Test
  public void aWriteNeedsAStagedTokenAndTheStagingPath() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String base = "content://" + TransportContract.AUTHORITY;

    assertNull(
        "no mode, no descriptor",
        provider.openFile(android.net.Uri.parse(base + "/stage/tok_pipe2"), null));
    assertNull(
        "a read is not a staged upload",
        provider.openFile(android.net.Uri.parse(base + "/stage/tok_pipe2"), "r"));
    assertNull(
        "a token that was never staged",
        provider.openFile(android.net.Uri.parse(base + "/stage/tok_pipe2"), "w"));
    call(provider, TransportContract.M_STAGE, "tok_pipe3", null);
    assertNull(
        "another path entirely",
        provider.openFile(android.net.Uri.parse(base + "/other/tok_pipe3"), "w"));
    assertNull(
        "a path with no token", provider.openFile(android.net.Uri.parse(base + "/stage"), "w"));
  }

  @Test
  public void aLiveStagedTokenGetsADescriptorAndStartsTheDrain() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    call(provider, TransportContract.M_STAGE, "tok_pipe5", null);
    android.net.Uri uri =
        android.net.Uri.parse("content://" + TransportContract.AUTHORITY + "/stage/tok_pipe5");

    android.os.ParcelFileDescriptor pfd = provider.openFile(uri, "w");
    assertNotNull("a live staged token gets a write descriptor", pfd);

    // Robolectric's createPipe hands back a read end that is not a live pipe, so no bytes cross
    // it here; what this proves is the wiring - a descriptor comes back and the drain thread runs
    // to completion. The copy, the cap and the failure are proven against drainStage directly in
    // JinStageDrainTest.
    java.io.File dir = new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "stage");
    java.io.File done = new java.io.File(dir, "tok_pipe5.done");
    long deadline = System.currentTimeMillis() + 5000;
    while (System.currentTimeMillis() < deadline && !done.exists()) Thread.sleep(20);
    pfd.close();

    assertTrue("the drain thread ran and marked the stage done", done.exists());
  }

  private Bundle textCommit(String token, String handle) throws Exception {
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"" + handle + "\",\"text\":\"hi\",\"ts\":" + System.currentTimeMillis() + "}");
    return call(provider, TransportContract.M_COMMIT, token, meta);
  }

  @Test
  public void aRequestThatCannotBeWrittenIsRefusedVisibly() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    provider.writer =
        (f, append) -> {
          throw new java.io.IOException("no space left");
        };

    Bundle c = textCommit("tok_write1", handle);

    assertEquals(
        "a disk that refuses the request is reported, not swallowed",
        TransportContract.E_MALFORMED, c.getString(TransportContract.K_ERROR));
    assertFalse(
        "and no half-written request is left for the bot",
        new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_REQ_tok_write1")
            .exists());
  }

  @Test
  public void aRequestThatCannotBeMovedIntoPlaceIsRefusedVisibly() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    provider.renamer = (from, to) -> false;

    Bundle c = textCommit("tok_write2", handle);

    assertEquals(
        TransportContract.E_MALFORMED, c.getString(TransportContract.K_ERROR));
    assertFalse(
        "the temporary file is not left behind",
        new java.io.File(
                RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_REQ_tok_write2.tmp")
            .exists());
  }

  @Test
  public void aBridgeRequestThatCannotBeWrittenIsRefusedVisibly() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    provider.writer =
        (f, append) -> {
          throw new java.io.IOException("no space left");
        };

    Bundle r = call(provider, TransportContract.M_LIST_CHATS, null, null);

    assertEquals(
        TransportContract.E_MALFORMED, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aBridgeRequestThatCannotBeMovedIsRefusedVisibly() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    provider.renamer = (from, to) -> false;

    Bundle r = call(provider, TransportContract.M_LIST_CHATS, null, null);

    assertEquals(
        TransportContract.E_MALFORMED, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aPipeThatCannotBeMadeGivesNoDescriptor() {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    call(provider, TransportContract.M_STAGE, "tok_pipe6", null);
    provider.pipeFactory =
        () -> {
          throw new java.io.IOException("no pipes left");
        };

    assertNull(
        "a pipe that cannot be made is reported as no descriptor, not a broken one",
        provider.openFile(
            android.net.Uri.parse(
                "content://" + TransportContract.AUTHORITY + "/stage/tok_pipe6"),
            "w"));
  }

  @Test
  public void aStagedFileThatCannotBeReadIsRefusedVisibly() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_unreadable", null);
    java.io.File dir = new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "stage");
    dir.mkdirs();
    // A directory where the staged bytes should be: it exists, and cannot be read as a file.
    new java.io.File(dir, "tok_unreadable.part").mkdirs();
    new java.io.File(dir, "tok_unreadable.done").createNewFile();

    Bundle c = commitWithFileMeta("tok_unreadable", handle);

    assertEquals(
        "bytes that cannot be read are reported, not hashed as if they were empty",
        TransportContract.E_MALFORMED, c.getString(TransportContract.K_ERROR));
  }

  @Test
  public void cancellingSomethingThatWasNeverStagedIsHarmless() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");

    Bundle r = call(provider, TransportContract.M_CANCEL, "tok_never_staged", null);

    assertTrue("nothing to take away is still a cancel that worked", r.getBoolean(TransportContract.K_OK));
  }

  @Test
  public void theAppsOwnCallerGetsNoDescriptor() {
    ShadowBinder.setCallingUid(android.os.Process.myUid());

    assertNull(
        "the app's own code does not go through the exported provider",
        provider.openFile(
            android.net.Uri.parse(
                "content://" + TransportContract.AUTHORITY + "/stage/tok_pipe7"),
            "w"));
  }

  @Test
  public void aUidSharedByTwoPackagesIsRefused() throws Exception {
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
        .setPackagesForUid(UID, PKG, "com.fake.other");

    Bundle r = call(provider, TransportContract.M_STAGE, "tok_shared", null);

    assertFalse(
        "a uid two packages share cannot be pinned to one signing cert",
        r.getBoolean(TransportContract.K_OK));
  }

  @Test
  public void aPackageWithNoSignersIsRefused() throws Exception {
    PackageInfo pi = new PackageInfo();
    pi.packageName = "com.fake.unsigned";
    android.content.pm.SigningInfo si = new android.content.pm.SigningInfo();
    shadowOf(si).setSignatures(new Signature[0]);
    pi.signingInfo = si;
    pi.signatures = null;
    PackageManager pm = RuntimeEnvironment.getApplication().getPackageManager();
    shadowOf(pm).installPackage(pi);
    shadowOf(pm).setPackagesForUid(UID, "com.fake.unsigned");

    Bundle r = call(provider, TransportContract.M_STAGE, "tok_unsigned", null);

    assertFalse(
        "a package that publishes no signer has no identity to grant",
        r.getBoolean(TransportContract.K_OK));
  }

  @Test
  public void aCommitInterruptedWhileWaitingForTheDrainStopsWaiting() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_wait1", null);
    // Bytes with no drain marker: the commit waits for the drain's EOF.
    stageFile("tok_wait1", ".part", new byte[] {1, 2, 3});

    final Bundle[] out = new Bundle[1];
    Thread t = new Thread(() -> out[0] = commitWithFileMeta("tok_wait1", handle));
    t.start();
    Thread.sleep(250);
    t.interrupt();
    t.join(5000);

    assertNotNull("the commit answers instead of hanging", out[0]);
    assertEquals(
        "an interrupted wait falls through to the honest answer",
        TransportContract.E_STAGE_INCOMPLETE, out[0].getString(TransportContract.K_ERROR));
  }

  @Test
  public void aBridgeCallInterruptedWhilePollingStopsPolling() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive(); // the bot looks alive, but it never writes an answer

    final Bundle[] out = new Bundle[1];
    Thread t = new Thread(() -> out[0] = call(provider, TransportContract.M_LIST_CHATS, null, null));
    t.start();
    Thread.sleep(300);
    t.interrupt();
    t.join(5000);

    assertNotNull("the bridge call answers instead of hanging", out[0]);
    assertEquals(
        "and says the bot is not answering",
        TransportContract.E_BOT_NOT_RUNNING, out[0].getString(TransportContract.K_ERROR));
  }

  @Test
  public void aBridgeAnswerWithNoGapSaysNothingAboutOne() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    Thread responder = respondOnce("{\"ok\":true,\"items\":\"[]\",\"cursor\":\"c1\"}");

    Bundle r = call(provider, TransportContract.M_LIST_CHATS, null, null);

    responder.join(3000);
    assertTrue(r.getBoolean(TransportContract.K_OK));
    assertFalse(
        "no gap is claimed when the bot did not report one",
        r.getBoolean(TransportContract.K_GAP));
  }

  @Test
  public void aCallWithNoMethodNameIsUnknownRatherThanACrash() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");

    Bundle r = provider.call(null, null, null);

    assertFalse("no method is not a method", r.getBoolean(TransportContract.K_OK));
    assertEquals(
        TransportContract.E_UNKNOWN_METHOD, r.getString(TransportContract.K_ERROR));
  }

  /** Puts a ledger entry the way a completed send would, so a retry has something to check. */
  private void ledgerEntry(String token, String handle, String fileSha) {
    String canon = "send|" + handle + "||x.bin|application/octet-stream";
    new com.vanipy.jin.transport.SyncLedger(RuntimeEnvironment.getApplication())
        .put(
            token,
            "meta-hash-unused-here",
            com.vanipy.jin.transport.SyncLedger.sha256Hex(canon.getBytes()),
            fileSha,
            "ref-" + token);
  }

  @Test
  public void aRetryWhoseBytesWereSweptSaysExpired() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    ledgerEntry("tok_retry7", handle, "the-sha-of-what-was-sent");
    // The retained bytes are gone, and the re-staged bytes never finished draining.
    stageFile("tok_retry7", ".part", new byte[] {1, 2, 3});

    Bundle c = commitWithFileMeta("tok_retry7", handle);

    assertEquals(
        "bytes that were swept cannot be re-verified, so the retry is expired, not resent",
        TransportContract.E_EXPIRED, c.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aRetryWhoseRetainedBytesCannotBeReadIsRefused() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    ledgerEntry("tok_retry8", handle, "the-sha-of-what-was-sent");
    java.io.File dir = new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "stage");
    dir.mkdirs();
    new java.io.File(dir, "tok_retry8.bin").mkdirs(); // a directory where the bytes should be

    Bundle c = commitWithFileMeta("tok_retry8", handle);

    assertEquals(
        TransportContract.E_MALFORMED, c.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aDrainThatFinishesWhileTheCommitWaitsIsPickedUp() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_wait2", null);
    stageFile("tok_wait2", ".part", new byte[] {1, 2, 3});
    // The drain's marker arrives while the commit is waiting for it.
    Thread drain =
        new Thread(
            () -> {
              try {
                Thread.sleep(200);
                stageFile("tok_wait2", ".done", null);
              } catch (Exception ignored) {
              }
            });
    drain.start();

    Bundle c = commitWithFileMeta("tok_wait2", handle);
    drain.join(3000);

    assertEquals(
        "the wait ends when the drain says it is done, and the commit goes on to the bot",
        TransportContract.E_BOT_NOT_RUNNING, c.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aBridgeCallThatNeverGetsAnAnswerGivesUpAtTheDeadline() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    final java.io.File alive =
        new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_ALIVE");
    // Keep the bot looking alive, so the loop can only end on its deadline and not on staleness.
    Thread keeper =
        new Thread(
            () -> {
              long end = System.currentTimeMillis() + 25000;
              while (System.currentTimeMillis() < end) {
                try {
                  alive.setLastModified(System.currentTimeMillis());
                  Thread.sleep(1000);
                } catch (Exception ignored) {
                }
              }
            });
    keeper.setDaemon(true);
    keeper.start();

    long started = System.currentTimeMillis();
    Bundle r = call(provider, TransportContract.M_LIST_CHATS, null, null);
    long took = System.currentTimeMillis() - started;

    assertEquals(
        "no answer by the deadline reads as the bot not running",
        TransportContract.E_BOT_NOT_RUNNING, r.getString(TransportContract.K_ERROR));
    assertTrue("it waited the deadline out rather than giving up early: " + took, took >= 19000);
  }

  @Test
  public void aMissingTokenIsRefusedWhereverOneIsAskedFor() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");

    assertEquals(
        "staging without a token is not staging",
        TransportContract.E_BAD_TOKEN,
        call(provider, TransportContract.M_STAGE, null, null).getString(TransportContract.K_ERROR));
    assertEquals(
        "and there is nothing to cancel without one",
        TransportContract.E_BAD_TOKEN,
        call(provider, TransportContract.M_CANCEL, null, null).getString(TransportContract.K_ERROR));
  }

  @Test
  public void aStagingPathWhoseTokenCannotBeOneGivesNoDescriptor() {
    grants.setEnabled(PKG, CERT_A, true, "/x");

    assertNull(
        "a token that could never be one gets no descriptor",
        provider.openFile(
            android.net.Uri.parse(
                "content://" + TransportContract.AUTHORITY + "/stage/not a token"),
            "w"));
  }

  @Test
  public void anOverflowedStageIsRefusedWithoutWaitingForADrain() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_over1", null);
    stageFile("tok_over1", ".part", new byte[] {1, 2, 3});
    stageFile("tok_over1", ".overflow", null); // the drain gave up on the size

    Bundle c = commitWithFileMeta("tok_over1", handle);

    assertEquals(
        TransportContract.E_FILE_TOO_LARGE, c.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aStaleAliveMarkerMeansTheBotIsNotRunning() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    java.io.File alive =
        new java.io.File(RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_ALIVE");
    alive.setLastModified(System.currentTimeMillis() - 60000); // last seen a minute ago

    Bundle r = call(provider, TransportContract.M_LIST_CHATS, null, null);

    assertEquals(
        TransportContract.E_BOT_NOT_RUNNING, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aCallerWithNoPackagesIsRefused() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    ShadowBinder.setCallingUid(999999); // a uid no package is installed under

    Bundle r = call(provider, TransportContract.M_STAGE, "tok_nopkg", null);

    assertFalse("no package, no identity, no call", r.getBoolean(TransportContract.K_OK));
  }

  @Test
  public void anOverflowThatArrivesDuringTheWaitEndsIt() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    call(provider, TransportContract.M_STAGE, "tok_over2", null);
    stageFile("tok_over2", ".part", new byte[] {1, 2, 3});
    Thread overflow =
        new Thread(
            () -> {
              try {
                Thread.sleep(200);
                stageFile("tok_over2", ".overflow", null);
              } catch (Exception ignored) {
              }
            });
    overflow.start();

    Bundle c = commitWithFileMeta("tok_over2", handle);
    overflow.join(3000);

    assertEquals(
        "an overflow that arrives while waiting ends the wait with the size refusal",
        TransportContract.E_FILE_TOO_LARGE, c.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aPackageThatPublishesItsSignersTheOldWayIsStillIdentified() throws Exception {
    PackageInfo pi = new PackageInfo();
    pi.packageName = "com.fake.legacy";
    pi.signingInfo = null; // an old package: no signing details at all
    pi.signatures = new Signature[] {new Signature(testCertBytes())};
    PackageManager pm = RuntimeEnvironment.getApplication().getPackageManager();
    shadowOf(pm).installPackage(pi);
    shadowOf(pm).setPackagesForUid(UID, "com.fake.legacy");
    grants.setEnabled("com.fake.legacy", CERT_A, true, "/x");

    Bundle r = call(provider, TransportContract.M_CAPABILITIES, null, null);

    assertTrue("an old package is still identified by its signatures", r.getBoolean(TransportContract.K_OK));
    assertTrue(
        "and the cert it was identified by is the one it published",
        new com.vanipy.jin.transport.GrantsStore(RuntimeEnvironment.getApplication())
            .seenApps()
            .stream()
            .anyMatch(a -> a.pkg.equals("com.fake.legacy") && a.cert.equals(CERT_A)));
  }

  @Test
  public void aPackageThatPublishesAnEmptyListOfSignersIsRefused() throws Exception {
    PackageInfo pi = new PackageInfo();
    pi.packageName = "com.fake.emptysigs";
    pi.signingInfo = null;
    pi.signatures = new Signature[0]; // the field is there, and says nothing
    PackageManager pm = RuntimeEnvironment.getApplication().getPackageManager();
    shadowOf(pm).installPackage(pi);
    shadowOf(pm).setPackagesForUid(UID, "com.fake.emptysigs");

    Bundle r = call(provider, TransportContract.M_STAGE, "tok_emptysigs", null);

    assertFalse(
        "an empty list of signers identifies nothing", r.getBoolean(TransportContract.K_OK));
  }

  @Test
  public void anAppWithoutAGrantCannotWrite() {
    grants.setEnabled(PKG, CERT_A, false, null);
    call(provider, TransportContract.M_STAGE, "tok_pipe4", null);
    android.net.Uri uri =
        android.net.Uri.parse("content://" + TransportContract.AUTHORITY + "/stage/tok_pipe4");

    assertNull("no grant, no descriptor", provider.openFile(uri, "w"));
  }

  @Test
  public void cancelTakesTheStagedFilesAway() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    call(provider, TransportContract.M_STAGE, "tok_cancel1", null);
    java.io.File part = stageFile("tok_cancel1", ".part", new byte[] {1, 2, 3});

    Bundle r = call(provider, TransportContract.M_CANCEL, "tok_cancel1", null);

    assertTrue(r.getBoolean(TransportContract.K_OK));
    assertFalse("the partial upload is gone", part.exists());
  }

  @Test
  public void anAnswerThatCannotBeParsedLeavesTheCallerWithNoAnswer() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    botAlive();
    respondOnce("this is not json");

    Bundle r = call(provider, TransportContract.M_POLL, "0", null);

    assertFalse(
        "an unreadable answer is not a page of results", r.getBoolean(TransportContract.K_OK));
    assertEquals(TransportContract.E_BOT_NOT_RUNNING, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aSendTheRuntimeRefusesReportsItsReason() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    botAlive();
    respondOnce("{\"ok\":false,\"error\":\"RELAY_DOWN\"}");
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"" + handle + "\",\"text\":\"hi\",\"ts\":" + System.currentTimeMillis() + "}");

    Bundle c = call(provider, TransportContract.M_COMMIT, "tok_refused1", meta);

    assertFalse("a refused send is not a success", c.getBoolean(TransportContract.K_OK));
    assertEquals(
        "the runtime's own reason is passed on, not flattened",
        "RELAY_DOWN",
        c.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aRequestThatCannotBeHandedOverFailsVisibly() throws Exception {
    grants.setEnabled(PKG, CERT_A, true, "/x");
    String handle = "aGFuZGxl";
    grants.setChatScope(PKG, handle, "send", true);
    // Something already sits where the request file has to go, so the rename cannot happen.
    java.io.File blocker =
        new java.io.File(
            RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_REQ_tok_blocked1");
    assertTrue(blocker.mkdirs());
    Bundle meta = new Bundle();
    meta.putString(
        TransportContract.K_META,
        "{\"chat\":\"" + handle + "\",\"text\":\"hi\",\"ts\":" + System.currentTimeMillis() + "}");

    Bundle c = call(provider, TransportContract.M_COMMIT, "tok_blocked1", meta);

    assertFalse(
        "a request that never reached the runtime is not a success",
        c.getBoolean(TransportContract.K_OK));
    assertEquals(TransportContract.E_MALFORMED, c.getString(TransportContract.K_ERROR));
    assertFalse(
        "and no half-written request is left behind",
        new java.io.File(
                RuntimeEnvironment.getApplication().getFilesDir(), "SYNC_REQ_tok_blocked1.tmp")
            .exists());
  }
}
