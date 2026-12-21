package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowApplication;

/**
 * What the boot receiver does with each broadcast it can get.
 *
 * <p>It is the path a phone takes after a reboot: the service comes back only when the bot was
 * running before, and never for the validation mode, so a reboot cannot quietly turn the bot on.
 */
@RunWith(RobolectricTestRunner.class)
public class BootReceiverTest {

  private static Application app() {
    return RuntimeEnvironment.getApplication();
  }

  private static ShadowApplication shadow() {
    return shadowOf(app());
  }

  private static void lastMode(String mode) {
    app()
        .getSharedPreferences("bot", Context.MODE_PRIVATE)
        .edit()
        .putString("last_mode", mode)
        .apply();
  }

  @Test
  public void aBroadcastWithNoIntentStartsNothing() {
    new BootReceiver().onReceive(app(), null);

    assertNull("no intent, nothing to act on", shadow().getNextStartedService());
  }

  @Test
  public void aBroadcastThatIsNotABootStartsNothing() {
    lastMode("bot");

    new BootReceiver().onReceive(app(), new Intent(Intent.ACTION_SCREEN_ON));

    assertNull("only a completed boot restarts the bot", shadow().getNextStartedService());
  }

  @Test
  public void aBootWithNoRememberedModeStartsNothing() {
    new BootReceiver().onReceive(app(), new Intent(Intent.ACTION_BOOT_COMPLETED));

    assertNull("nothing was running before the reboot", shadow().getNextStartedService());
  }

  @Test
  public void aBootAfterValidationOnlyStartsNothing() {
    lastMode("validate");

    new BootReceiver().onReceive(app(), new Intent(Intent.ACTION_BOOT_COMPLETED));

    assertNull("validation is not a bot run to resume", shadow().getNextStartedService());
  }

  @Test
  public void aBootAfterALiveBotStartsItInTheModeItRan() {
    lastMode("bot");

    new BootReceiver().onReceive(app(), new Intent(Intent.ACTION_BOOT_COMPLETED));

    Intent started = shadow().getNextStartedService();
    assertNotNull("a bot that was running comes back", started);
    assertEquals(
        "started as the foreground service it was",
        new ComponentName(app(), BotService.class),
        started.getComponent());
    assertEquals("in the mode it was running", "bot", started.getStringExtra("mode"));
  }

  @Test
  public void aStartTheSystemRefusesIsSwallowedRatherThanCrashingTheReceiver() {
    lastMode("bot");
    Context refusing =
        new ContextWrapper(app()) {
          @Override
          public ComponentName startForegroundService(Intent intent) {
            throw new IllegalStateException("app is in background");
          }
        };

    // The broadcast completes: a receiver that throws takes the process down, and the user's
    // next manual start is what resumes the bot.
    new BootReceiver().onReceive(refusing, new Intent(Intent.ACTION_BOOT_COMPLETED));
  }
}
