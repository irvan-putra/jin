package com.vanipy.jin;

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
