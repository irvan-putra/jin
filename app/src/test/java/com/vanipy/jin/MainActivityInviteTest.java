package com.vanipy.jin;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
  public void aRunThatEndsBeforeTheInviteIsAskedSaysToStartTheBot() throws Exception {
    MainActivity a = (MainActivity) runningActivity();
    java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
    a.botRunning = () -> reads.getAndDecrement() > 0;
    // The read that picks the button's action still sees the run; the invitation's own check,
    // a moment later, does not.
    reads.set(1);
    File dir = RuntimeEnvironment.application.getFilesDir();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();

    String toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast();
    assertTrue(
        "a bot that stopped between the two reads is named as stopped: " + toast,
        toast != null && toast.startsWith("Start the bot first"));
    assertFalse("and nothing is asked of it", new File(dir, "INVITE_REQ").exists());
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
  public void anInviteRequestThatCannotBeWrittenAsksNothingAndSaysNothing() throws Exception {
    MainActivity a = (MainActivity) runningActivity();
    a.fileWriter =
        (f, append) -> {
          throw new java.io.IOException("no space left");
        };
    File dir = RuntimeEnvironment.application.getFilesDir();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();

    assertFalse("no request is left for the runtime", new File(dir, "INVITE_REQ").exists());
    assertNull(
        "and it does not claim to be preparing one",
        org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
  }
}
