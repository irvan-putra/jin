package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Intent;
import android.os.Looper;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import java.io.File;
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

/** What the one big button does in each state, including the battery cost of going live. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityBatteryTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  private static File dir() {
    return RuntimeEnvironment.application.getFilesDir();
  }

  private static void idle(long millis) {
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
  }

  private Activity ready() throws Exception {
    try (FileWriter w = new FileWriter(new File(dir(), "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static DrawerLayout drawerOf(Activity a) {
    return a.findViewById(R.id.drawerLayout);
  }

  @Test
  public void goingLiveFirstExplainsWhatItCostsInBattery() throws Exception {
    Activity a = ready();

    a.findViewById(R.id.primaryButton).performClick();

    AlertDialog d = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull("the cost is disclosed before the first live start", d);
    assertTrue(
        "and titled so it is clear what is being asked: " + Shadows.shadowOf(d).getTitle(),
        Shadows.shadowOf(d).getTitle().toString().contains("battery"));

    d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    Intent settings = Shadows.shadowOf(a).getNextStartedActivity();
    assertNotNull("continuing asks Android for the exemption", settings);
    assertEquals(
        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        settings.getAction());
    Intent svc =
        Shadows.shadowOf((Application) RuntimeEnvironment.application).getNextStartedService();
    assertNotNull("and the bot is asked to go live", svc);
    assertEquals("live", svc.getStringExtra("mode"));
  }

  @Test
  public void backingOutOfTheBatteryPromptStartsNothing() throws Exception {
    Activity a = ready();
    a.findViewById(R.id.primaryButton).performClick();

    ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
    idle(50);

    assertNull(
        "a declined prompt leaves the bot stopped",
        Shadows.shadowOf((Application) RuntimeEnvironment.application).getNextStartedService());
  }

  @Test
  public void theInviteIsRefusedWhenTheBotStoppedMeanwhile() throws Exception {
    try (FileWriter w = new FileWriter(new File(dir(), "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    new File(dir(), "RUNNING").createNewFile();
    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();
    // The bot stops between the screen being drawn and the button being pressed.
    new File(dir(), "RUNNING").delete();

    a.findViewById(R.id.primaryButton).performClick();

    assertTrue(
        "the invite is refused rather than left waiting: " + ShadowToast.getTextOfLatestToast(),
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Start the bot first"));
    assertNull("and no QR dialog opens", ShadowAlertDialog.getLatestAlertDialog());
  }

  @Test
  public void theProbeFileOpensTheMenuForTheHarness() throws Exception {
    new File(dir(), "MENU_PROBE").createNewFile();
    Activity a = ready();

    a.findViewById(R.id.primaryButton).performClick();

    assertTrue(
        "a harness that cannot tap the edge still gets the menu open",
        drawerOf(a).isDrawerOpen(GravityCompat.START));
  }
}
