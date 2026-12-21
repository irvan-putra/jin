package com.vanipy.jin.transport;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** What a staged write does to disk: it lands whole, or it is refused visibly. */
public class JinStageDrainTest {

  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void aWriteUnderTheCapLandsWholeAndMarksItselfDone() throws Exception {
    File part = new File(tmp.getRoot(), "t.part");
    File overflow = new File(tmp.getRoot(), "t.overflow");
    File done = new File(tmp.getRoot(), "t.done");
    byte[] payload = "hello from the calling app".getBytes();

    JinProvider.drainStage(new ByteArrayInputStream(payload), part, overflow, done);

    assertArrayEquals(
        "every byte the caller wrote is in the part", payload, Files.readAllBytes(part.toPath()));
    assertTrue("and the part is marked complete", done.exists());
    assertFalse("nothing overflowed", overflow.exists());
  }

  @Test
  public void aWriteOverTheCapIsThrownAwayAndMarkedOverflow() throws Exception {
    File part = new File(tmp.getRoot(), "big.part");
    File overflow = new File(tmp.getRoot(), "big.overflow");
    File done = new File(tmp.getRoot(), "big.done");
    byte[] payload = new byte[(int) TransportContract.DEFAULT_MAX_BYTES + 1];

    JinProvider.drainStage(new ByteArrayInputStream(payload), part, overflow, done);

    assertFalse("an oversized part is not left behind for the runtime to send", part.exists());
    assertTrue("the refusal is visible on disk", overflow.exists());
    assertFalse("and it is never marked complete", done.exists());
  }

  @Test
  public void aWriteThatCannotBeStoredLeavesNothingBehind() throws Exception {
    // A directory where the part should go: the file can never be created.
    File part = tmp.newFolder("blocked.part");
    Files.write(new File(part, "keep").toPath(), "x".getBytes());
    File overflow = new File(tmp.getRoot(), "blocked.overflow");
    File done = new File(tmp.getRoot(), "blocked.done");
    InputStream in = new ByteArrayInputStream("bytes".getBytes());

    JinProvider.drainStage(in, part, overflow, done);

    assertTrue("the failure is contained, not thrown at the thread", part.isDirectory());
    assertFalse(done.exists());
    assertFalse(overflow.exists());
  }
}
