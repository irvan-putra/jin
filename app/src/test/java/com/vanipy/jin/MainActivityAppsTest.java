package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import com.vanipy.jin.transport.GrantsStore;
import com.vanipy.jin.transport.SyncLedger;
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

/** The connected-apps list: what it says when nobody has asked, and what allowing an app does. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityAppsTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";
  private static final String CALLER = "com.fake.caller";
  private static final byte[] CERT_BYTES = "cert-bytes-for-this-test".getBytes();

  private Activity activity() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static String cert() {
    return SyncLedger.sha256Hex(CERT_BYTES);
  }

  @Test
  public void withNoAppsItSaysWhatWillAppearThere() throws Exception {
    Activity a = activity();

    a.findViewById(R.id.menuApps).performClick();

    assertNotNull("the empty list still explains itself", ShadowAlertDialog.getLatestAlertDialog());
    assertTrue(
        "and says the apps stay blocked until allowed",
        ((android.widget.TextView)
                ShadowAlertDialog.getLatestAlertDialog().findViewById(android.R.id.message))
            .getText()
            .toString()
            .contains("stay blocked until you allow them"));
  }

  @Test
  public void anAppThatHasAskedIsListedAndBlocked() throws Exception {
    GrantsStore store = new GrantsStore(RuntimeEnvironment.application);
    store.recordSeen(CALLER, cert());
    Activity a = activity();

    a.findViewById(R.id.menuApps).performClick();

    assertNotNull(ShadowAlertDialog.getLatestAlertDialog());
    assertFalse("nothing is allowed by being seen", store.isAuthorized(CALLER, cert()));
  }

  @Test
  public void allowingAnAppTurnsTheGrantOnAndSaysWherePerChatChoicesComeFrom() throws Exception {
    GrantsStore store = new GrantsStore(RuntimeEnvironment.application);
    store.recordSeen(CALLER, cert());
    Activity a = activity();
    a.findViewById(R.id.menuApps).performClick();

    ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null, 0, 0);

    assertTrue("the app is allowed now", store.isAuthorized(CALLER, cert()));
    assertEquals("with a prefix derived from the package name", "/caller", store.prefixFor(CALLER));
    assertTrue(
        "and it says where the per-chat choices are: " + ShadowToast.getTextOfLatestToast(),
        ShadowToast.getTextOfLatestToast() != null
            && ShadowToast.getTextOfLatestToast().contains("Per-chat choices appear here"));
  }

  @Test
  public void anAppThatAlreadyHasAPrefixKeepsIt() throws Exception {
    GrantsStore store = new GrantsStore(RuntimeEnvironment.application);
    store.recordSeen(CALLER, cert());
    store.setEnabled(CALLER, cert(), false, "/given");
    Activity a = activity();

    a.findViewById(R.id.menuApps).performClick();
    ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null, 0, 0);

    assertTrue("the app is allowed", store.isAuthorized(CALLER, cert()));
    assertEquals("and the prefix it was given is not replaced", "/given", store.prefixFor(CALLER));
  }

  @Test
  public void takingTheAllowanceBackTurnsTheGrantOffAndAsksForNoPerChatChoices() throws Exception {
    GrantsStore store = new GrantsStore(RuntimeEnvironment.application);
    store.recordSeen(CALLER, cert());
    Activity a = activity();
    a.findViewById(R.id.menuApps).performClick();

    android.widget.ListView list = ShadowAlertDialog.getLatestAlertDialog().getListView();
    list.performItemClick(null, 0, 0);
    assertTrue("allowed first", store.isAuthorized(CALLER, cert()));
    org.robolectric.shadows.ShadowToast.reset();
    list.performItemClick(null, 0, 0);

    assertFalse("the tick taken back is the grant taken back", store.isAuthorized(CALLER, cert()));
    assertNull(
        "and nothing is said about per-chat choices for an app that is not allowed",
        ShadowToast.getTextOfLatestToast());
  }

  @Test
  public void aChatListThatCannotBeParsedSaysPerChatChoicesComeLater() throws Exception {
    GrantsStore store = new GrantsStore(RuntimeEnvironment.application);
    store.recordSeen(CALLER, cert());
    try (java.io.FileWriter w =
        new java.io.FileWriter(
            new java.io.File(RuntimeEnvironment.application.getFilesDir(), "SYNC_CHATS"))) {
      w.write("not json at all");
    }
    Activity a = activity();

    a.findViewById(R.id.menuApps).performClick();
    ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null, 0, 0);

    assertTrue("the app is allowed", store.isAuthorized(CALLER, cert()));
    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "and it says the per-chat choices come later: " + toast,
        toast != null && toast.contains("Per-chat choices appear here"));
  }
}
