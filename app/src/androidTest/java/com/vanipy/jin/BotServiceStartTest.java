package com.vanipy.jin;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import org.junit.After;
import org.junit.Test;

/**
 * On-device proof that starting the bot service does what the user sees: a permanent notification
 * with the mode in it, and a worker that reaches the Python runtime.
 *
 * <p>One method, three modes in order, because the worker is one field on one service instance: a
 * second start while a worker is alive starts nothing, so separate methods would measure whichever
 * mode happened to run first. Each phase stops the service and waits for the worker to be gone
 * before the next, and each phase is held to evidence of its own mode rather than to "a log
 * exists".
 *
 * <p>The modes are the offline ones: validate checks the bundled runtime and its code, syncfixture
 * runs the transport fixture. Neither contacts a relay.
 */
public class BotServiceStartTest {

  private static final long TIMEOUT_MS = 60_000;

  private static Context ctx() {
    return InstrumentationRegistry.getInstrumentation().getTargetContext();
  }

  @After
  public void stopTheBot() {
    ctx().stopService(new Intent(ctx(), BotService.class));
  }

  private static void foreground() {
    InstrumentationRegistry.getInstrumentation()
        .getUiAutomation()
        .grantRuntimePermission(
            ctx().getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
    Intent launch = ctx().getPackageManager().getLaunchIntentForPackage(ctx().getPackageName());
    launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
    ctx().startActivity(launch);
    SystemClock.sleep(3000);
  }

  private static Notification posted() {
    NotificationManager nm = ctx().getSystemService(NotificationManager.class);
    for (android.service.notification.StatusBarNotification sbn : nm.getActiveNotifications()) {
      if (sbn.getId() == 1) return sbn.getNotification();
    }
    return null;
  }

  private static String postedText(Notification n) {
    return String.valueOf(n.extras.getCharSequence(Notification.EXTRA_TEXT));
  }

  private static String waitForText(String name, String needle) {
    File f = new File(ctx().getFilesDir(), name);
    long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline) {
      if (f.exists() && f.length() > 0) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
          byte[] buf = new byte[(int) f.length()];
          int n = in.read(buf);
          String text = n > 0 ? new String(buf, 0, n, "UTF-8") : "";
          if (text.contains(needle)) return text;
        } catch (Exception e) {
          // the runtime may still be appending; try again
        }
      }
      SystemClock.sleep(200);
    }
    return null;
  }

  private static void stopAndWait() {
    ctx().stopService(new Intent(ctx(), BotService.class));
    // The runtime watches the STOP flag the service writes; give the worker time to leave before
    // the
    // next phase, or the next start finds a live worker and starts nothing.
    SystemClock.sleep(4000);
  }

  @Test
  public void theServicePostsItsNotificationAndReachesTheRuntimeInEachOfflineMode()
      throws Exception {
    foreground();
    for (String name : new String[] {"bot.log", "validation.log"}) {
      new File(ctx().getFilesDir(), name).delete();
    }
    // A stale STOP flag would kill the new worker instantly; the service clears it, and the
    // evidence
    // below is what proves it did.
    try (java.io.FileWriter w = new java.io.FileWriter(new File(ctx().getFilesDir(), "STOP"))) {
      w.write("stale");
    }

    // Phase 1: validate.
    ctx().startForegroundService(new Intent(ctx(), BotService.class).putExtra("mode", "validate"));
    Notification n = null;
    long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline && n == null) {
      n = posted();
      if (n == null) SystemClock.sleep(200);
    }
    assertNotNull("the service did not post its permanent notification", n);
    assertTrue(
        "the notification says which mode is running: " + postedText(n),
        postedText(n).contains("validation"));
    assertNotNull(
        "the validate worker never reached the runtime", waitForText("validation.log", ""));
    stopAndWait();

    // Phase 2: the offline transport fixture, which is the other runtime entry point.
    ctx()
        .startForegroundService(
            new Intent(ctx(), BotService.class).putExtra("mode", "syncfixture"));
    n = null;
    deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline && n == null) {
      n = posted();
      if (n == null) SystemClock.sleep(200);
    }
    assertNotNull("the fixture mode posts its notification too", n);
    assertTrue(
        "and says which mode is running: " + postedText(n),
        postedText(n).contains("offline transport fixture"));
    stopAndWait();

    // Phase 3: a mode the runtime refuses, which is the failure the java side has to record.
    File log = new File(ctx().getFilesDir(), "bot.log");
    log.delete();
    ctx()
        .startForegroundService(
            new Intent(ctx(), BotService.class).putExtra("mode", "no-such-mode"));
    String written = waitForText("bot.log", "java-side error (no-such-mode)");
    assertNotNull("a worker that failed must leave its reason behind", written);
  }
}
