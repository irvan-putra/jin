package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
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

/** The drawer's menu items and the states the activity can open in. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityWiringTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  private static File dir() {
    return RuntimeEnvironment.application.getFilesDir();
  }

  private Activity activity(boolean running) throws Exception {
    try (FileWriter w = new FileWriter(new File(dir(), "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    if (running) new File(dir(), "RUNNING").createNewFile();
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static void idle(long millis) {
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
  }

  private static String message(AlertDialog d) {
    TextView t = d.findViewById(android.R.id.message);
    return t == null ? "" : t.getText().toString();
  }

  /**
   * The logs dialog carries its text in a scrollable TextView, not in the message slot. The longest
   * text in the dialog is the log itself; the title and the buttons are short.
   */
  private static String dialogText(AlertDialog d) {
    java.util.List<TextView> all = new java.util.ArrayList<>();
    collectText(d.getWindow().getDecorView(), all);
    String longest = "";
    for (TextView t : all) {
      String s = t.getText().toString();
      if (s.length() > longest.length()) longest = s;
    }
    return longest;
  }

  private static void collectText(View v, java.util.List<TextView> out) {
    if (v instanceof TextView) out.add((TextView) v);
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) collectText(g.getChildAt(i), out);
    }
  }

  private static EditText editTextIn(AlertDialog d) {
    return find(d.getWindow().getDecorView(), EditText.class);
  }

  private static <T extends View> T find(View v, Class<T> type) {
    if (type.isInstance(v)) return type.cast(v);
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        T hit = find(g.getChildAt(i), type);
        if (hit != null) return hit;
      }
    }
    return null;
  }

  @Test
  public void theOfflineProbeAsksTheServiceToValidate() throws Exception {
    Activity a = activity(true);

    a.findViewById(R.id.menuProbe).performClick();

    Intent svc =
        Shadows.shadowOf((Application) RuntimeEnvironment.application).getNextStartedService();
    assertNotNull("the probe is handed to the bot service", svc);
    assertEquals("validate", svc.getStringExtra("mode"));
    assertTrue(
        "and the phone says where its output goes",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Offline probe running"));
  }

  @Test
  public void aPublishStillInFlightIsReattachedOnOpen() throws Exception {
    a("tok-12345678");
    new File(dir(), "PUBLISH_REQ").createNewFile();

    Robolectric.buildActivity(MainActivity.class).setup().get();

    assertTrue(
        "reopening the app does not lose a publish that is still running",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("A publish is still running"));
  }

  @Test
  public void aPublishThatFinishedWhileClosedIsForgotten() throws Exception {
    a("tok-12345678");

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    assertNull(
        "with nothing in flight the reference is dropped",
        a.getSharedPreferences("bot", Activity.MODE_PRIVATE)
            .getString("pending_publish_token", null));
  }

  private static void a(String token) throws Exception {
    try (FileWriter w = new FileWriter(new File(dir(), "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    RuntimeEnvironment.application
        .getSharedPreferences("bot", Activity.MODE_PRIVATE)
        .edit()
        .putString("pending_publish_token", token)
        .commit();
  }

  @Test
  public void anUnreadableStateFileStillOpensTheApp() throws Exception {
    try (FileWriter w = new FileWriter(new File(dir(), "bot_state.json"))) {
      w.write("this is not json");
    }

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    assertNotNull(
        "a corrupt state file does not stop the screen opening",
        a.findViewById(R.id.primaryButton));
    assertFalse(a.isFinishing());
  }

  @Test
  public void theDisclosureOpensTheSystemPicker() throws Exception {
    Activity a = activity(true);

    a.findViewById(R.id.publishButton).performClick();
    ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    org.robolectric.shadows.ShadowActivity.IntentForResult started =
        Shadows.shadowOf(a).getNextStartedActivityForResult();
    assertNotNull("choosing to pick a file opens the picker", started);
    assertEquals(Intent.ACTION_OPEN_DOCUMENT, started.intent.getAction());
    assertEquals("*/*", started.intent.getType());
  }

  @Test
  public void theLogsDialogShowsTheEndOfTheLog() throws Exception {
    StringBuilder log = new StringBuilder();
    for (int i = 0; i < 500; i++) log.append("line ").append(i).append('\n');
    log.append("THE LAST LINE\n");
    try (FileWriter w = new FileWriter(new File(dir(), "bot.log"))) {
      w.write(log.toString());
    }
    Activity a = activity(true);

    a.findViewById(R.id.menuLogs).performClick();

    String shown = dialogText(ShadowAlertDialog.getLatestAlertDialog());
    assertTrue("the newest lines are the ones shown: " + shown, shown.contains("THE LAST LINE"));
    assertTrue(
        "and they are labelled with the file they came from", shown.contains("== bot.log =="));
  }

  @Test
  public void aLogThatCannotBeReadIsSkippedRatherThanShownAsEmpty() throws Exception {
    // A directory where the log should be: reading it throws.
    new File(dir(), "bot.log").mkdirs();
    Activity a = activity(true);

    a.findViewById(R.id.menuLogs).performClick();

    String shown = dialogText(ShadowAlertDialog.getLatestAlertDialog());
    assertTrue(
        "a log that cannot be read is skipped, and the view says plainly that there is nothing: "
            + shown,
        shown.contains("nothing yet"));
    assertFalse("with no crash: " + shown, shown.contains("Exception"));
  }

  @Test
  public void pairingSendsTheAddressTheOwnerTyped() throws Exception {
    Activity a = activity(true);
    a.findViewById(R.id.menuPairBidik).performClick();
    AlertDialog d = ShadowAlertDialog.getLatestAlertDialog();

    editTextIn(d).setText("bidik@relay.example");
    d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    File req = new File(dir(), "PAIR_BIDIK_REQ");
    assertTrue("the request is left for the runtime", req.exists());
    assertEquals(
        "carrying the address the owner typed",
        "bidik@relay.example",
        new String(java.nio.file.Files.readAllBytes(req.toPath()), "UTF-8"));
    assertTrue(
        "and the phone says where to look",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Pairing address sent"));
  }

  @Test
  public void pairingWithNoAddressAsksForNothing() throws Exception {
    Activity a = activity(true);
    a.findViewById(R.id.menuPairBidik).performClick();

    ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    assertFalse("an empty address sends no request", new File(dir(), "PAIR_BIDIK_REQ").exists());
  }

  @Test
  public void aPairingRequestThatCannotBeWrittenSaysSo() throws Exception {
    // A directory where the request should go: writing it throws.
    new File(dir(), "PAIR_BIDIK_REQ").mkdirs();
    Activity a = activity(true);
    a.findViewById(R.id.menuPairBidik).performClick();
    AlertDialog d = ShadowAlertDialog.getLatestAlertDialog();

    editTextIn(d).setText("bidik@relay.example");
    d.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    idle(50);

    assertTrue(
        "a pairing that could not be recorded is reported: " + ShadowToast.getTextOfLatestToast(),
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Could not write pairing request"));
  }

  @Test
  public void aRunningBotWithNoStateFileServesNoChats() throws Exception {
    new File(dir(), "RUNNING").createNewFile();

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    assertTrue(
        "no state file is no chats, not a crash",
        ((TextView) a.findViewById(R.id.statusMeta)).getText().toString().contains("No chats yet"));
  }

  @Test
  public void oneChatIsSaidInTheSingular() throws Exception {
    try (FileWriter w = new FileWriter(new File(dir(), "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{\"c1\":{}}}");
    }
    new File(dir(), "RUNNING").createNewFile();

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    assertTrue(
        "one chat reads as one chat: " + ((TextView) a.findViewById(R.id.statusMeta)).getText(),
        ((TextView) a.findViewById(R.id.statusMeta))
            .getText()
            .toString()
            .contains("Serving 1 chat."));
  }

  @Test
  public void theProbeFileDoesNotReopenAMenuThatIsAlreadyOpen() throws Exception {
    new File(dir(), "MENU_PROBE").createNewFile();
    Activity a = activity(false);
    androidx.drawerlayout.widget.DrawerLayout drawer = a.findViewById(R.id.drawerLayout);
    drawer.openDrawer(androidx.core.view.GravityCompat.START);

    a.findViewById(R.id.primaryButton).performClick();
    idle(50);

    assertNotNull("the button still does what it does", ShadowAlertDialog.getLatestAlertDialog());
    assertTrue(
        "and the menu is still open", drawer.isDrawerOpen(androidx.core.view.GravityCompat.START));
  }

  @Test
  public void publishingWithNoStateFileAsksForTheAccountFirst() throws Exception {
    new File(dir(), "bot_state.json").delete();
    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    a.findViewById(R.id.publishButton).performClick();

    assertTrue(
        "no state file means no account yet: " + ShadowToast.getTextOfLatestToast(),
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Create the bot account first"));
  }

  @Test
  public void anEmptyLogIsShownAsEmpty() throws Exception {
    try (FileWriter w = new FileWriter(new File(dir(), "bot.log"))) {
      w.write("");
    }
    Activity a = activity(true);

    a.findViewById(R.id.menuLogs).performClick();

    String shown = dialogText(ShadowAlertDialog.getLatestAlertDialog());
    assertTrue("the file is named: " + shown, shown.startsWith("== bot.log =="));
  }

  @Test
  public void aPublishStillInFlightIsReattachedFromItsProgressFile() throws Exception {
    a("tok-12345678");
    new File(dir(), "PUBLISH_PROG").createNewFile();

    Robolectric.buildActivity(MainActivity.class).setup().get();

    assertTrue(
        "a progress file alone means the publish is still running",
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("A publish is still running"));
  }


  @Test
  public void aStateFileThatCannotBeReadReadsAsNoState() throws Exception {
    new File(dir(), "bot_state.json").mkdirs(); // a directory where the state should be

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    assertTrue(
        "a state that cannot be read is no state at all: "
            + ((TextView) a.findViewById(R.id.statusTitle)).getText(),
        ((TextView) a.findViewById(R.id.statusTitle)).getText().toString().contains("Set up"));
  }

  @Test
  public void theProbeLeavesAMenuThatIsAlreadyOpenAlone() throws Exception {
    new File(dir(), "MENU_PROBE").createNewFile();
    Activity a = activity(false);
    androidx.drawerlayout.widget.DrawerLayout drawer = a.findViewById(R.id.drawerLayout);
    drawer.openDrawer(androidx.core.view.GravityCompat.START);

    // The probe is read on the refresh tick, so let one tick pass with the menu already open.
    idle(1700);

    assertTrue(
        "the menu stays open rather than being reopened under the user",
        drawer.isDrawerOpen(androidx.core.view.GravityCompat.START));
  }

  @Test
  public void aPhoneThatCannotDescribeTheAppStillShowsTheScreen() throws Exception {
    // The version line reads the app's own package; a package manager that cannot answer for it
    // must not stop the screen from opening.
    org.robolectric.android.controller.ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class);
    MainActivity a = c.get();
    a.packageInfo =
        () -> {
          throw new IllegalStateException("no such package");
        };

    c.setup();

    assertNotNull("the screen still opens", a.findViewById(R.id.primaryButton));
    assertFalse("and it is not finishing", a.isFinishing());
  }

  @Test
  public void aStateFileThatCannotBeParsedSaysNoChatsRatherThanCrashing() throws Exception {
    new File(dir(), "RUNNING").createNewFile();
    try (FileWriter w = new FileWriter(new File(dir(), "bot_state.json"))) {
      w.write("this is not json at all");
    }

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    String meta = ((TextView) a.findViewById(R.id.statusMeta)).getText().toString();
    assertTrue(
        "a state file that cannot be parsed reads as no chats served: " + meta,
        meta.contains("No chats yet") || meta.contains("Serving 0"));
    assertFalse(a.isFinishing());
  }
}
