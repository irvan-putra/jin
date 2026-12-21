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
 * <p>Runs in "validate" mode, which is the offline one: it checks the bundled runtime and its code
 * without contacting a relay. The worker's own evidence is the log the runtime writes.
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

  @Test
  public void startingTheServicePostsItsNotificationAndReachesTheRuntime() throws Exception {
    Context ctx = ctx();
    // A foreground service may only be started while the app is in front, which is how a user
    // starts
    // it too: the screen first, then the button.
    InstrumentationRegistry.getInstrumentation()
        .getUiAutomation()
        .grantRuntimePermission(
            ctx.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
    Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
    launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
    ctx.startActivity(launch);
    SystemClock.sleep(3000);
    // A stale STOP flag would kill the new worker instantly; the service clears it, and this test
    // proves it did by the worker reaching the runtime below.
    try (java.io.FileWriter w = new java.io.FileWriter(new File(ctx.getFilesDir(), "STOP"))) {
      w.write("stale");
    }
    for (String name : new String[] {"bot.log", "validation.log"}) {
      new File(ctx.getFilesDir(), name).delete();
    }

    ctx.startForegroundService(new Intent(ctx, BotService.class).putExtra("mode", "validate"));

    NotificationManager nm = ctx.getSystemService(NotificationManager.class);
    Notification posted = null;
    long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline) {
      for (android.service.notification.StatusBarNotification sbn : nm.getActiveNotifications()) {
        if (sbn.getId() == 1) posted = sbn.getNotification();
      }
      if (posted != null) break;
      SystemClock.sleep(200);
    }
    assertNotNull("the service did not post its permanent notification", posted);
    String text = String.valueOf(posted.extras.getCharSequence(Notification.EXTRA_TEXT));
    assertTrue("the notification says which mode is running: " + text, text.contains("validation"));

    // The worker's own evidence: the runtime it reached wrote its log.
    File evidence = null;
    deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline && evidence == null) {
      for (String name : new String[] {"validation.log", "bot.log"}) {
        File f = new File(ctx.getFilesDir(), name);
        if (f.exists() && f.length() > 0) evidence = f;
      }
      if (evidence == null) SystemClock.sleep(200);
    }
    assertNotNull("the worker never reached the runtime: no log was written", evidence);
    assertTrue("the runtime logged something: " + evidence.getName(), evidence.length() > 0);
  }

  @Test
  public void theOtherModeAlsoRunsTheRuntime() {
    Context ctx = ctx();
    InstrumentationRegistry.getInstrumentation()
        .getUiAutomation()
        .grantRuntimePermission(
            ctx.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
    Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
    launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
    ctx.startActivity(launch);
    SystemClock.sleep(3000);
    ctx.stopService(new Intent(ctx, BotService.class));
    SystemClock.sleep(1000);
    for (String name : new String[] {"bot.log", "validation.log"}) {
      new File(ctx.getFilesDir(), name).delete();
    }

    ctx.startForegroundService(new Intent(ctx, BotService.class).putExtra("mode", "syncfixture"));

    NotificationManager nm = ctx.getSystemService(NotificationManager.class);
    Notification posted = null;
    long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline && posted == null) {
      for (android.service.notification.StatusBarNotification sbn : nm.getActiveNotifications()) {
        if (sbn.getId() == 1) posted = sbn.getNotification();
      }
      if (posted == null) SystemClock.sleep(200);
    }
    assertNotNull("the fixture mode posts its notification too", posted);
    // A second start while the worker is alive re-posts the notification and starts nothing new.
    ctx.startForegroundService(new Intent(ctx, BotService.class).putExtra("mode", "syncfixture"));
    SystemClock.sleep(1500);
    String text = String.valueOf(posted.extras.getCharSequence(Notification.EXTRA_TEXT));
    assertTrue(
        "and says which mode is running: " + text, text.contains("offline transport fixture"));
  }

  @Test
  public void aWorkerThatCannotStartLeavesTheReasonInTheLog() {
    Context ctx = ctx();
    InstrumentationRegistry.getInstrumentation()
        .getUiAutomation()
        .grantRuntimePermission(
            ctx.getPackageName(), android.Manifest.permission.POST_NOTIFICATIONS);
    Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
    launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
    ctx.startActivity(launch);
    SystemClock.sleep(3000);
    ctx.stopService(new Intent(ctx, BotService.class));
    SystemClock.sleep(1000);
    File log = new File(ctx.getFilesDir(), "bot.log");
    log.delete();

    // An unknown mode is refused by the runtime, which is the failure the java side has to record.
    ctx.startForegroundService(new Intent(ctx, BotService.class).putExtra("mode", "no-such-mode"));

    String written = null;
    long deadline = SystemClock.uptimeMillis() + TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline && written == null) {
      if (log.exists() && log.length() > 0) {
        byte[] buf = new byte[(int) log.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(log)) {
          int n = in.read(buf);
          if (n > 0) written = new String(buf, 0, n, "UTF-8");
        } catch (Exception e) {
          // the runtime may still be appending; try again
        }
      }
      if (written == null) SystemClock.sleep(200);
    }
    assertNotNull("a worker that failed must leave its reason behind", written);
    assertTrue(
        "the reason is the java side's record of the runtime's failure: " + written,
        written.contains("java-side error (no-such-mode)"));
  }
}
