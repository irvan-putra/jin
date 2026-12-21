package com.vanipy.jin.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Application;
import java.io.File;
import java.io.FileOutputStream;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/** The outbound dedup ledger: retry, reuse, pruning, and the files it has to survive. */
@RunWith(RobolectricTestRunner.class)
public class SyncLedgerTest {

  private Application app;
  private File ledger;

  @Before
  public void setUp() {
    app = RuntimeEnvironment.getApplication();
    ledger = new File(app.getFilesDir(), "SYNC_LEDGER");
    if (ledger.exists()) assertTrue(ledger.delete());
  }

  private void writeLedger(String text) throws Exception {
    try (FileOutputStream out = new FileOutputStream(ledger)) {
      out.write(text.getBytes("UTF-8"));
    }
  }

  @Test
  public void aTokenThatWasNeverSeenIsNotAReuse() throws Exception {
    assertNull("nothing recorded for this token", new SyncLedger(app).check("tok", "hash"));
  }

  @Test
  public void aRetryWithTheSameHashGetsTheOriginalRefBack() throws Exception {
    SyncLedger sync = new SyncLedger(app);
    sync.put("tok", "hash", "meta", "fileSha", "ref-1");

    assertEquals("the same send, idempotent", "ref-1", sync.check("tok", "hash"));
    JSONObject entry = sync.entry("tok");
    assertNotNull("and it is on record", entry);
    assertEquals("with the meta hash it was sent with", "meta", entry.getString("metaHash"));
    assertEquals("the file hash", "fileSha", entry.getString("fileSha"));
  }

  @Test
  public void aSecondSendOfTheSameTokenWithDifferentContentIsRefused() throws Exception {
    SyncLedger sync = new SyncLedger(app);
    sync.put("tok", "hash", "meta", "fileSha", "ref-1");

    try {
      sync.check("tok", "another-hash");
      fail("token reuse with different content has to be refused");
    } catch (SyncLedger.ReuseException expected) {
      // what the contract asks for
    }
  }

  @Test
  public void aWritePrunesWhatIsOlderThanAWeek() throws Exception {
    long eightDaysAgo = System.currentTimeMillis() - 8L * 24 * 3600 * 1000;
    writeLedger(
        "{\"old\":{\"hash\":\"h\",\"metaHash\":\"m\",\"fileSha\":\"f\",\"ref\":\"r\",\"ts\":"
            + eightDaysAgo
            + "}}");
    SyncLedger sync = new SyncLedger(app);

    sync.put("fresh", "hash", "meta", "fileSha", "ref-2");

    assertNull("the week-old token is gone", sync.entry("old"));
    assertNotNull("the one just written is there", sync.entry("fresh"));
  }

  @Test
  public void aPruneLeavesRecentEntriesAndAnythingThatIsNotAnEntryAlone() throws Exception {
    long now = System.currentTimeMillis();
    writeLedger(
        "{\"plain\":\"not an entry\","
            + "\"old\":{\"hash\":\"h\",\"metaHash\":\"m\",\"fileSha\":\"f\",\"ref\":\"r\",\"ts\":"
            + (now - 8L * 24 * 3600 * 1000)
            + "},\"recent\":{\"hash\":\"h2\",\"metaHash\":\"m2\",\"fileSha\":\"f2\",\"ref\":\"r2\",\"ts\":"
            + now
            + "}}");
    SyncLedger sync = new SyncLedger(app);

    sync.put("fresh", "hash", "meta", "fileSha", "ref-6");

    assertNull("the week-old entry is pruned", sync.entry("old"));
    assertNotNull("the recent one is kept", sync.entry("recent"));
    assertNotNull("the one just written is there", sync.entry("fresh"));
    assertTrue(
        "and a value that is not an entry is left where it is",
        new String(java.nio.file.Files.readAllBytes(ledger.toPath()), "UTF-8").contains("plain"));
  }

  @Test
  public void aLedgerThatCannotBeParsedReadsAsEmptyRatherThanThrowing() throws Exception {
    writeLedger("not json at all");

    assertNull("nothing is read out of a broken file", new SyncLedger(app).check("tok", "hash"));
  }

  @Test
  public void aLedgerThatCannotBeWrittenLeavesNoHalfFile() throws Exception {
    // The ledger path is a directory, so the write and the rename both fail. What matters is
    // that the ledger answers instead of throwing: the caller is mid-send.
    assertTrue(ledger.mkdirs());
    SyncLedger sync = new SyncLedger(app);

    sync.put("tok", "hash", "meta", "fileSha", "ref-3");

    assertNull("a write that failed recorded nothing", sync.check("tok", "hash"));
    assertFalse(
        "and the temporary file was not left behind",
        new File(app.getFilesDir(), "SYNC_LEDGER.tmp").exists());
  }

  @Test
  public void aWriteThatCannotEvenStartIsSwallowedRatherThanThrownAtTheCaller() throws Exception {
    // The temporary file's own path is taken by a directory, so the write cannot start at all.
    assertTrue(new File(app.getFilesDir(), "SYNC_LEDGER.tmp").mkdirs());

    new SyncLedger(app).put("tok", "hash", "meta", "fileSha", "ref-4");

    assertNull("nothing was recorded", new SyncLedger(app).check("tok", "hash"));
  }

  @Test
  public void aTimestampJsonCannotHoldRecordsNothing() throws Exception {
    // JSON refuses a non-finite number, which is the one thing this write can be handed that it
    // cannot store. The answer is to record nothing rather than to throw at the caller mid-send.
    new SyncLedger(app).put("tok", "hash", "meta", "fileSha", "ref-5", Double.NaN);

    assertNull("no entry for a send that could not be recorded", new SyncLedger(app).entry("tok"));
  }

  @Test
  public void aStatusFileThatIsNotThereReadsAsUnknown() {
    assertNull("no status yet", new SyncLedger(app).statusOf(app, "ref-1"));
  }

  @Test
  public void aStatusFileIsReadBackAsTheJsonItHolds() throws Exception {
    File status = new File(app.getFilesDir(), "SYNC_STATUS_ref-1");
    try (FileOutputStream out = new FileOutputStream(status)) {
      out.write("{\"status\":\"delivered\"}".getBytes("UTF-8"));
    }

    JSONObject read = new SyncLedger(app).statusOf(app, "ref-1");

    assertNotNull("the status is on disk", read);
    assertEquals("delivered", read.getString("status"));
  }

  @Test
  public void aStatusFileThatCannotBeReadReadsAsUnknown() {
    assertTrue(new File(app.getFilesDir(), "SYNC_STATUS_ref-2").mkdirs());

    assertNull("a directory is not a status", new SyncLedger(app).statusOf(app, "ref-2"));
  }

  @Test
  public void anAlgorithmNoJvmHasHashesToNothingRatherThanThrowing() {
    assertEquals(
        "the failure path of the digest is an empty hash, not an exception",
        "",
        SyncLedger.hexDigest("NO-SUCH-DIGEST", "abc".getBytes()));
  }

  @Test
  public void theHashIsTheSha256OfTheBytesInUpperCaseHex() {
    assertEquals(
        "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
        SyncLedger.sha256Hex("abc".getBytes()));
  }
}
