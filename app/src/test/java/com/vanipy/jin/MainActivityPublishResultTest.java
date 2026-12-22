package com.vanipy.jin;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.os.Looper;
import android.widget.TextView;
import com.vanipy.jin.transport.SyncLedger;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.time.Duration;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

/** What a publish result says: the three states a chat can end in, and the two ways it fails. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityPublishResultTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  private Activity activity() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    new File(dir, "RUNNING").createNewFile();
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static void idle(long seconds) {
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds));
  }

  private static String publishThroughThePicker(Activity a, byte[] payload) throws Exception {
    File picked = new File(RuntimeEnvironment.application.getCacheDir(), "picked.xdc");
    try (FileOutputStream out = new FileOutputStream(picked)) {
      out.write(payload);
    }
    Intent data = new Intent();
    data.setData(android.net.Uri.fromFile(picked));
    ((MainActivity) a).onActivityResult(43, Activity.RESULT_OK, data);
    String sha = SyncLedger.sha256Hex(payload).toLowerCase();
    idle(2);
    return sha;
  }

  private static String token(Activity a) {
    return a.getSharedPreferences("bot", Activity.MODE_PRIVATE)
        .getString("pending_publish_token", "");
  }

  private static void writeDone(String json) throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "PUBLISH_DONE"))) {
      w.write(json);
    }
  }

  private static String shownMessage() {
    assertNotNull("a result is shown", ShadowAlertDialog.getLatestAlertDialog());
    TextView t =
        (TextView) ShadowAlertDialog.getLatestAlertDialog().findViewById(android.R.id.message);
    return t.getText().toString();
  }

  @Test
  public void aPartialResultSaysWhatArrivedAndWhatToRetry() throws Exception {
    Activity a = activity();
    String sha = publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    writeDone(
        "{\"request\":\""
            + token(a)
            + "\",\"sha256\":\""
            + sha
            + "\",\"published\":{\"chat-1\":{\"ingest_pending\":true}},"
            + "\"partial\":{\"chat-2\":{\"error\":\"replay failed\"}}}");
    idle(3);

    String message = shownMessage();
    assertTrue(
        "a chat that got the bubble but not its history still counts as delivered: " + message,
        message.contains("Delivered to 2 chat(s); fully ready in 1."));
    assertTrue(
        "and the one still recovering is named as such: " + message,
        message.contains("Earlier history recovery is pending in 1 chats."));
    assertTrue(
        "the half-delivered chats say retrying the same file is the fix: " + message,
        message.contains("Delivered but history replay failed in 1 chat(s); retry the SAME file"));
    assertTrue(
        "with the reason each one gave: " + message,
        message.contains("chat chat-2: replay failed"));
  }

  @Test
  public void aResultThatCannotBeReadIsReportedNotSwallowed() throws Exception {
    Activity a = activity();
    publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    writeDone("this is not json");
    idle(3);

    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "an unreadable answer is reported: " + toast,
        toast != null && toast.startsWith("Publish result unreadable"));
  }

  @Test
  public void aPublishNobodyAnswersStopsWaitingAndSaysSo() throws Exception {
    MainActivity a = (MainActivity) activity();
    final long[] now = {1000L};
    a.clock = () -> now[0];
    publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    now[0] = 70000L;
    idle(2);

    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "a minute without an answer is reported, not waited out forever: " + toast,
        toast != null && toast.startsWith("Publish timed out"));
  }

  @Test
  public void anAnswerWithNoChatsAndNoErrorsSaysOnlyWhatArrived() throws Exception {
    Activity a = activity();
    String sha = publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    writeDone("{\"request\":\"" + token(a) + "\",\"sha256\":\"" + sha + "\"}");
    idle(3);

    String message = shownMessage();
    assertTrue(
        "nothing published, nothing skipped, nothing failed: " + message,
        message.startsWith("Published to 0 chat(s)."));
    assertTrue("and no empty sections are tacked on", !message.contains("Errors:"));
  }

  @Test
  public void aChatListedWithAValueThatIsNotARecordIsJustNotCounted() throws Exception {
    Activity a = activity();
    String sha = publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    writeDone(
        "{\"request\":\""
            + token(a)
            + "\",\"sha256\":\""
            + sha
            + "\",\"published\":{\"chat-1\":\"yes\"}}");
    idle(3);

    String message = shownMessage();
    assertTrue(
        "a published entry that is not a record counts as published but not adopted: " + message,
        message.contains("Published to 1 chat(s)."));
    assertTrue("and no adoption is claimed", !message.contains("Recovered the already-delivered"));
  }

  @Test
  public void aPartialEntryThatIsNotARecordStillNamesItsChat() throws Exception {
    Activity a = activity();
    String sha = publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    writeDone(
        "{\"request\":\""
            + token(a)
            + "\",\"sha256\":\""
            + sha
            + "\",\"partial\":{\"chat-2\":\"broken\"}}");
    idle(3);

    String message = shownMessage();
    assertTrue(
        "the chat is named even when its record is not one: " + message,
        message.contains("chat chat-2:"));
    assertTrue(
        "and it says the file is the fix: " + message, message.contains("retry the SAME file"));
  }

  @Test
  public void anAnswerForAnotherRequestStopsWaitingWhenTheMinuteIsUp() throws Exception {
    MainActivity a = (MainActivity) activity();
    final long[] now = {1000L};
    a.clock = () -> now[0];
    publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    writeDone("{\"request\":\"someone-else\",\"published\":{\"a\":{}}}");
    now[0] = 70000L;
    idle(3);

    assertNull(
        "a stale answer shows nothing, even after the minute",
        ShadowAlertDialog.getLatestAlertDialog());
    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "and it does not claim a timeout it did not have: " + toast,
        toast == null || !toast.startsWith("Publish timed out"));
  }

  @Test
  public void anAnswerAboutAnotherFileStopsWaitingWhenTheMinuteIsUp() throws Exception {
    MainActivity a = (MainActivity) activity();
    final long[] now = {1000L};
    a.clock = () -> now[0];
    publishThroughThePicker(a, "xdc-bytes".getBytes("UTF-8"));

    writeDone(
        "{\"request\":\"" + token(a) + "\",\"sha256\":\"deadbeef\",\"published\":{\"a\":{}}}");
    now[0] = 70000L;
    idle(3);

    assertNull(
        "an answer about another file is not this publish's",
        ShadowAlertDialog.getLatestAlertDialog());
  }

  @Test
  public void aResultWithNoHashAndEmptySectionsStillReportsWhatWasPublished() throws Exception {
    Activity a = activity();
    publishThroughThePicker(a, new byte[] {1, 2, 3});
    writeDone(
        "{\"request\":\""
            + token(a)
            + "\",\"published\":{\"chatA\":{}},\"partial\":{},\"errors\":{}}");

    idle(3);

    String msg = shownMessage();
    assertTrue("the published chat is counted: " + msg, msg.contains("Published to 1 chat(s)."));
    assertTrue("an empty partial section says nothing: " + msg, !msg.contains("history replay"));
    assertTrue("an empty error section says nothing: " + msg, !msg.contains("Errors:"));
  }

  @Test
  public void aReattachedPublishWithNoSavedHashTrustsTheResultItGets() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    new File(dir, "RUNNING").createNewFile();
    new File(dir, "PUBLISH_REQ").createNewFile();
    RuntimeEnvironment.application
        .getSharedPreferences("bot", Activity.MODE_PRIVATE)
        .edit()
        .putString("pending_publish_token", "tok-87654321")
        .commit();

    // Reattaching: the token survived the restart, the hash did not.
    Robolectric.buildActivity(MainActivity.class).setup().get();
    writeDone(
        "{\"request\":\"tok-87654321\",\"sha256\":\"a-sha-this-run-never-saw\",\"published\":{\"chatA\":{}}}");

    idle(3);

    assertTrue(
        "with no hash to compare, the result the bot sent is the result: " + shownMessage(),
        shownMessage().contains("Published to 1 chat(s)."));
  }
}
