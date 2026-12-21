package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/**
 * What the service says about itself before its worker starts: the mode in the notification, the
 * mode remembered for a restart, and the foreground call each Android version wants.
 *
 * <p>The worker itself is not started here: it calls into the bundled Python, which only a device
 * has. BotServiceStartTest covers that half.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class BotServiceModeTest {

  private static Service start(Intent intent) {
    Service s = Robolectric.buildService(BotService.class).create().get();
    s.onStartCommand(intent, 0, 1);
    return s;
  }

  private static Intent mode(String mode) {
    return new Intent(RuntimeEnvironment.application, BotService.class).putExtra("mode", mode);
  }

  private static String postedText(Service s) {
    Notification n = Shadows.shadowOf(s).getLastForegroundNotification();
    assertNotNull("the service must show a permanent notification", n);
    return String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT));
  }

  @Test
  public void theLiveModeSaysWhatIsRunning() {
    Service s = start(mode("live"));

    assertTrue(
        "the notification names the delivery bot: " + postedText(s),
        postedText(s).contains("tindak delivery bot running"));
    assertEquals(
        "and the mode is remembered for a restart",
        "live",
        RuntimeEnvironment.application.getSharedPreferences("bot", 0).getString("last_mode", ""));
  }

  @Test
  public void theProvisionModeSaysWhatItIsDoing() {
    Service s = start(mode("provision"));

    assertTrue(
        "creating the account is what the user sees: " + postedText(s),
        postedText(s).contains("creating bot account"));
  }

  @Test
  public void aRestartWithNoIntentResumesTheModeTheUserChose() {
    RuntimeEnvironment.application
        .getSharedPreferences("bot", 0)
        .edit()
        .putString("last_mode", "live")
        .commit();

    // START_STICKY restarts arrive with a null intent.
    Service s = start(null);

    assertTrue(
        "a restart resumes what was running: " + postedText(s),
        postedText(s).contains("tindak delivery bot running"));
  }

  @Test
  public void anEmptyModeFallsBackToTheModeTheUserChose() {
    RuntimeEnvironment.application
        .getSharedPreferences("bot", 0)
        .edit()
        .putString("last_mode", "syncfixture")
        .commit();

    Service s = start(mode(""));

    assertTrue(
        "an empty extra is not a mode: " + postedText(s),
        postedText(s).contains("offline transport fixture running"));
  }

  @Test
  public void aStaleStopFlagIsClearedBeforeTheWorkerStarts() throws Exception {
    File stop = new File(RuntimeEnvironment.application.getFilesDir(), "STOP");
    try (java.io.FileWriter w = new java.io.FileWriter(stop)) {
      w.write("stale");
    }

    start(mode("validate"));

    assertTrue("the flag that would kill the new worker is gone", !stop.exists());
  }

  @Test
  @Config(sdk = 27)
  public void anOlderAndroidGetsThePlainForegroundCall() {
    Service s = start(mode("syncfixture"));

    assertTrue(
        "the offline fixture says so: " + postedText(s),
        postedText(s).contains("offline transport fixture running"));
    assertNotNull(Shadows.shadowOf(s).getLastForegroundNotification());
  }
}
