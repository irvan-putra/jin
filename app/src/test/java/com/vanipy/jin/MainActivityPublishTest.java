package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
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
  public void theResultIsOnlyTakenForTheRequestThatAskedForIt() throws Exception {
    Activity a = activity(true, true);
    String sha = publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));
    String token =
        a.getSharedPreferences("bot", Activity.MODE_PRIVATE).getString("pending_publish_token", "");
    File dir = RuntimeEnvironment.application.getFilesDir();

    // An answer to somebody else's request: ignored, and the poll keeps waiting.
    try (FileWriter w = new FileWriter(new File(dir, "PUBLISH_DONE"))) {
      w.write("{\"request\":\"someone-else\",\"sha256\":\"" + sha + "\",\"published\":{\"a\":{}}}");
    }
    idle(3);
    assertNull("a stale answer shows no result", ShadowAlertDialog.getLatestAlertDialog());

    // The real answer.
    try (FileWriter w = new FileWriter(new File(dir, "PUBLISH_DONE"))) {
      w.write(
          "{\"request\":\""
              + token
              + "\",\"sha256\":\""
              + sha
              + "\",\"published\":{\"chat-1\":{\"adopted\":true},\"chat-2\":{}},"
              + "\"skipped\":{\"chat-3\":{}},\"errors\":{\"chat-4\":\"relay down\"}}");
    }
    idle(3);

    assertNotNull("the result is shown", ShadowAlertDialog.getLatestAlertDialog());
    String message =
        ((android.widget.TextView)
                ShadowAlertDialog.getLatestAlertDialog().findViewById(android.R.id.message))
            .getText()
            .toString();
    assertTrue(
        "the count of chats it reached: " + message, message.contains("Published to 2 chat(s)."));
    assertTrue(
        "the ones that already had it: " + message,
        message.contains("Already had this exact file: 1."));
    assertTrue(
        "the adopted bubbles: " + message,
        message.contains(
            "Recovered the already-delivered app bubble without sending a duplicate: 1."));
    assertTrue("and the failures: " + message, message.contains("chat-4: relay down"));
    assertEquals(
        "the pending reference is cleared once the result is taken",
        null,
        a.getSharedPreferences("bot", Activity.MODE_PRIVATE)
            .getString("pending_publish_token", null));
  }

  @Test
  public void anAnswerForAnotherFileIsIgnored() throws Exception {
    Activity a = activity(true, true);
    String token;
    publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));
    token =
        a.getSharedPreferences("bot", Activity.MODE_PRIVATE).getString("pending_publish_token", "");
    File dir = RuntimeEnvironment.application.getFilesDir();

    try (FileWriter w = new FileWriter(new File(dir, "PUBLISH_DONE"))) {
      w.write("{\"request\":\"" + token + "\",\"sha256\":\"deadbeef\",\"published\":{\"a\":{}}}");
    }
    idle(3);

    assertNull(
        "an answer about another file is not this publish's result",
        ShadowAlertDialog.getLatestAlertDialog());
  }

  private static void idle(long seconds) {
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        .idleFor(java.time.Duration.ofSeconds(seconds));
  }

  /** Hands the activity a picked file the way the picker does, and returns the sha it recorded. */
  private static String publishThroughThePicker(Activity a, byte[] payload) throws Exception {
    File picked = new File(RuntimeEnvironment.application.getCacheDir(), "picked.xdc");
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(picked)) {
      out.write(payload);
    }
    Intent data = new Intent();
    data.setData(android.net.Uri.fromFile(picked));
    ((MainActivity) a).onActivityResult(43, Activity.RESULT_OK, data);
    String sha = com.vanipy.jin.transport.SyncLedger.sha256Hex(payload).toLowerCase();
    idle(2);
    return sha;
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

  @Test
  public void aPublishFileThatCannotBeKeptIsRefused() throws Exception {
    Activity a = activity(true, true);
    ((MainActivity) a).renamer = (from, to) -> false;

    try {
      ((MainActivity) a).queuePublish(new java.io.ByteArrayInputStream(new byte[] {1, 2, 3}));
      org.junit.Assert.fail("a file that cannot be kept must not look queued");
    } catch (java.io.IOException e) {
      assertTrue(
          "the refusal says what failed: " + e.getMessage(),
          e.getMessage().contains("Could not retain publish file"));
    }
  }

  @Test
  public void aRequestThatCannotBeQueuedIsRefused() throws Exception {
    Activity a = activity(true, true);
    ((MainActivity) a).renamer =
        (from, to) -> !to.getName().equals("PUBLISH_REQ") && from.renameTo(to);

    try {
      ((MainActivity) a).queuePublish(new java.io.ByteArrayInputStream(new byte[] {1, 2, 3}));
      org.junit.Assert.fail("a request that cannot be queued must not look queued");
    } catch (java.io.IOException e) {
      assertTrue(
          "the refusal says what failed: " + e.getMessage(),
          e.getMessage().contains("Could not queue publish request"));
    }
  }
}
