package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import java.io.File;
import java.io.FileWriter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

/** Publishing a new mini app: who may, and what it asks for before anything is sent. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityPublishTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  private Activity activity(boolean provisioned, boolean running) throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write(
          provisioned
              ? "{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}"
              : "{}");
    }
    if (running) new File(dir, "RUNNING").createNewFile();
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  @Test
  public void publishingNeedsABotAccountFirst() throws Exception {
    Activity a = activity(false, true);

    a.findViewById(R.id.publishButton).performClick();

    assertTrue(
        "the refusal says what to do first",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Create the bot account first"));
    assertNull("and nothing opens", ShadowAlertDialog.getLatestAlertDialog());
  }

  @Test
  public void publishingNeedsTheBotRunning() throws Exception {
    Activity a = activity(true, false);

    a.findViewById(R.id.publishButton).performClick();

    assertTrue(
        "a paused bot has nobody to publish to",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Start the bot first"));
  }

  @Test
  public void queueingAPublishStagesTheFileAndQueuesTheRequest() throws Exception {
    Activity a = activity(true, true);
    byte[] payload = "xdc-bytes".getBytes("UTF-8");

    ((MainActivity) a).queuePublish(new java.io.ByteArrayInputStream(payload));

    File dir = RuntimeEnvironment.application.getFilesDir();
    String sha = com.vanipy.jin.transport.SyncLedger.sha256Hex(payload).toLowerCase();
    assertTrue(
        "the bytes are kept under the hash the runtime will verify",
        new File(dir, "publish-" + sha + ".xdc").exists());
    File req = new File(dir, "PUBLISH_REQ");
    assertTrue("the request is queued", req.exists());
    String[] lines =
        new String(java.nio.file.Files.readAllBytes(req.toPath()), "UTF-8").split("\n");
    assertEquals("publish-" + sha + ".xdc", lines[0]);
    assertTrue("with the token that correlates the answer", lines[1].length() > 8);
    assertEquals(
        "and the token is remembered across a recreate",
        lines[1],
        a.getSharedPreferences("bot", Activity.MODE_PRIVATE)
            .getString("pending_publish_token", ""));
  }

  @Test
  public void aSecondPublishWhileOneIsPendingIsRefused() throws Exception {
    Activity a = activity(true, true);
    ((MainActivity) a).queuePublish(new java.io.ByteArrayInputStream(new byte[] {1, 2, 3}));

    try {
      ((MainActivity) a).queuePublish(new java.io.ByteArrayInputStream(new byte[] {4, 5, 6}));
      org.junit.Assert.fail("a publish already in flight has to be refused");
    } catch (java.io.IOException expected) {
      assertTrue("and it says why", expected.getMessage().contains("still pending"));
    }
  }

  @Test
  public void publishingAsksBeforeItSendsAnythingToEveryChat() throws Exception {
    Activity a = activity(true, true);

    a.findViewById(R.id.publishButton).performClick();

    assertNotNull("the disclosure comes first", ShadowAlertDialog.getLatestAlertDialog());
    // What the picker does with the answer is the next chunk; the picker itself is a document
    // picker
    // request this test cannot observe through Robolectric's activity-for-result shadow, so it is
    // not
    // asserted here rather than asserted weakly.
  }
}
