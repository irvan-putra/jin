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
import android.widget.Button;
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

/**
 * The invitation the bot writes back: the QR that appears, and what the phone says when none does.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityInvitePollTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";
  private static final String DEEP_LINK = "openpgp4fpr:abc123#jin&v=1";

  private Activity runningActivity() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    new File(dir, "RUNNING").createNewFile();
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  /**
   * What the bot writes when the invitation is ready: the drawing, the deep link, and the marker.
   */
  private static void invitationReady(Activity a) throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    File svg = new File(dir, "invite.svg");
    try (FileWriter w = new FileWriter(svg)) {
      w.write("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"></svg>");
    }
    // The poll only accepts a drawing written after the tap, so stamp it forward.
    svg.setLastModified(System.currentTimeMillis() + 5000);
    try (FileWriter w = new FileWriter(new File(dir, "invite.txt"))) {
      w.write(DEEP_LINK + "\n");
    }
    new File(dir, "INVITE_DONE").createNewFile();
  }

  private static void idle(long millis) {
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
  }

  @Test
  public void aReadyInvitationIsShownAsAScannableCode() throws Exception {
    Activity a = runningActivity();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    invitationReady(a);
    idle(600);

    AlertDialog d = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull("the invitation appears once the bot writes it", d);
    assertTrue(
        "titled so the user knows what to do with it: " + Shadows.shadowOf(d).getTitle(),
        Shadows.shadowOf(d).getTitle().toString().startsWith("Bot invitation"));

    d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    Intent started =
        Shadows.shadowOf((Application) RuntimeEnvironment.application).getNextStartedActivity();
    assertNotNull("with an app for the deep link, opening it hands that app the link", started);
    assertEquals(DEEP_LINK, started.getDataString());
  }

  @Test
  public void aPhoneThatRefusesTheLinkSaysToScanInstead() throws Exception {
    MainActivity a = (MainActivity) runningActivity();
    // The default opener, with the platform refusing the intent: this is the case its catch is
    // for, and the case the user is told about.
    a.activityStarter =
        i -> {
          throw new IllegalStateException("no activity takes " + i.getDataString());
        };

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    invitationReady(a);
    idle(600);
    ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "a link nothing on the phone takes is answered the same way as a missing app: " + toast,
        toast != null && toast.startsWith("Delta Chat app not found"));
  }

  @Test
  public void openingItWithoutDeltaChatOnThePhoneSaysToScanInstead() throws Exception {
    MainActivity a = (MainActivity) runningActivity();
    final String[] tried = new String[1];
    a.deepLinkOpener =
        qr -> {
          tried[0] = qr;
          return false;
        };

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    invitationReady(a);
    idle(600);
    ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    assertEquals("the button tries the link the bot wrote", DEEP_LINK, tried[0]);
    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "no app to open the deep link, so the phone offers the QR: " + toast,
        toast != null && toast.startsWith("Delta Chat app not found"));
  }

  @Test
  public void aWaitWithNothingYetKeepsWaiting() throws Exception {
    Activity a = runningActivity();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    idle(600);

    assertNull("nothing to show yet", ShadowAlertDialog.getLatestAlertDialog());

    // The bot answers on a later pass of the poll.
    invitationReady(a);
    idle(600);

    assertNotNull(
        "the wait carries on until the invitation is there",
        ShadowAlertDialog.getLatestAlertDialog());
  }

  @Test
  public void anInvitationThatNeverArrivesStopsWaitingAndSaysSo() throws Exception {
    MainActivity a = (MainActivity) runningActivity();
    final long[] now = {1000L};
    a.clock = () -> now[0];

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    now[0] = 11000L;
    idle(600);

    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "ten seconds without an answer is reported, not waited out forever: " + toast,
        toast != null && toast.startsWith("QR not ready"));
  }

  @Test
  public void aDoneMarkerWithoutADrawingKeepsWaiting() throws Exception {
    Activity a = runningActivity();
    File dir = RuntimeEnvironment.application.getFilesDir();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    new File(dir, "INVITE_DONE").createNewFile();
    idle(600);

    assertNull("there is nothing to show yet", ShadowAlertDialog.getLatestAlertDialog());
  }

  @Test
  public void aDrawingOlderThanTheTapKeepsWaiting() throws Exception {
    Activity a = runningActivity();
    File dir = RuntimeEnvironment.application.getFilesDir();

    ((Button) a.findViewById(R.id.primaryButton)).performClick();
    File svg = new File(dir, "invite.svg");
    try (FileWriter w = new FileWriter(svg)) {
      w.write("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"></svg>");
    }
    // Left over from an earlier tap, not the answer to this one.
    svg.setLastModified(System.currentTimeMillis() - 60000);
    new File(dir, "INVITE_DONE").createNewFile();
    idle(600);

    assertNull(
        "a drawing from before the tap is not this tap's answer",
        ShadowAlertDialog.getLatestAlertDialog());
  }
}
