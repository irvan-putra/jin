package com.vanipy.jin;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.widget.Button;
import java.io.File;
import java.io.FileWriter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowToast;

/**
 * The invitation: what the button asks the running bot for, and what it says when there is no
 * answer.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityInviteTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  private Activity runningActivity() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    new File(dir, "RUNNING").createNewFile();
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  @Test
  public void theInviteButtonAsksTheRunningBotForOne() throws Exception {
    Activity a = runningActivity();
    File dir = RuntimeEnvironment.application.getFilesDir();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();

    assertTrue("the request is left for the runtime", new File(dir, "INVITE_REQ").exists());
    assertFalse("and any older result was cleared first", new File(dir, "INVITE_DONE").exists());
  }

  @Test
  public void anInviteThatNeverArrivesSaysSoInsteadOfHanging() throws Exception {
    Activity a = runningActivity();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        .idleFor(java.time.Duration.ofSeconds(11));

    assertTrue(
        "the wait ends with a message rather than a dialog that never opens",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("QR not ready"));
  }
}
