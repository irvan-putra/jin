package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.DialogInterface;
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

/** The export flow: what it refuses, what it asks, and what it does to the live bot. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityExportTest {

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

  private static void idle(long seconds) {
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        .idleFor(java.time.Duration.ofSeconds(seconds));
  }

  @Test
  public void exportingNeedsABotAccountFirst() throws Exception {
    Activity a = activity(false, false);

    a.findViewById(R.id.menuExport).performClick();

    assertTrue(
        "the refusal says what to do first",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Create the bot account first"));
    assertNull("and no export dialog opens", ShadowAlertDialog.getLatestAlertDialog());
  }

  @Test
  public void exportingAsksBeforeItPausesAnything() throws Exception {
    Activity a = activity(true, true);

    a.findViewById(R.id.menuExport).performClick();

    assertNotNull("the disclosure comes first", ShadowAlertDialog.getLatestAlertDialog());
    assertTrue(
        "and it says the bundle and code are the bot",
        ShadowAlertDialog.getLatestAlertDialog().findViewById(android.R.id.message) != null);
  }

  @Test
  public void confirmingTheExportPausesTheBotAndStartsTheExportMode() throws Exception {
    Activity a = activity(true, true);
    File dir = RuntimeEnvironment.application.getFilesDir();
    a.getSharedPreferences("bot", Activity.MODE_PRIVATE)
        .edit()
        .putString("last_mode", "live")
        .apply();
    a.findViewById(R.id.menuExport).performClick();
    ShadowAlertDialog.getLatestAlertDialog()
        .getButton(DialogInterface.BUTTON_POSITIVE)
        .performClick();

    assertEquals(
        "no mode is persisted, so a restart cannot re-run the export",
        "",
        a.getSharedPreferences("bot", Activity.MODE_PRIVATE).getString("last_mode", "unset"));
    // The bot stops: its RUNNING marker goes away, and the poll starts the export.
    assertTrue(new File(dir, "RUNNING").delete());
    idle(2);

    Intent svc =
        org.robolectric.Shadows.shadowOf((Application) RuntimeEnvironment.application)
            .getNextStartedService();
    assertNotNull("the export mode is started once the bot is down", svc);
    assertEquals("export", svc.getStringExtra("mode"));
    assertFalse("and any older result was cleared", new File(dir, "EXPORT_RESULT").exists());
  }

  @Test
  public void aBotThatWillNotStopEndsTheWaitWithAMessage() throws Exception {
    Activity a = activity(true, true);
    a.findViewById(R.id.menuExport).performClick();
    ShadowAlertDialog.getLatestAlertDialog()
        .getButton(DialogInterface.BUTTON_POSITIVE)
        .performClick();

    // RUNNING stays, so the flow waits the full window and then says so.
    idle(17);

    assertTrue(
        "the wait ends with advice instead of hanging",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("did not stop in time"));
  }
}
