package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Looper;
import android.widget.TextView;
import com.vanipy.jin.transport.GrantsStore;
import com.vanipy.jin.transport.SyncLedger;
import java.io.File;
import java.io.FileWriter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlertDialog;

/** The per-chat half of a grant: which chats an app may send into, and read from. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityChatGrantsTest {

  private static final String CALLER = "com.fake.caller";
  private static final byte[] CERT_BYTES = "cert-bytes-for-this-test".getBytes();
  private static final String HANDLE = "+628111@chatmail.example";
  private static final String NAME = "Wati";

  private static String cert() {
    return SyncLedger.sha256Hex(CERT_BYTES);
  }

  private Activity activityWithChats() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"bot-fixture@chatmail.example\",\"chats\":{}}");
    }
    try (FileWriter w = new FileWriter(new File(dir, "SYNC_CHATS"))) {
      w.write("[{\"handle\":\"" + HANDLE + "\",\"name\":\"" + NAME + "\"}]");
    }
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static String message(AlertDialog d) {
    TextView t = d.findViewById(android.R.id.message);
    return t == null ? "" : t.getText().toString();
  }

  @Test
  public void allowingAChatForSendOffersTheChatsTheBotIsIn() throws Exception {
    GrantsStore store = new GrantsStore(RuntimeEnvironment.application);
    store.recordSeen(CALLER, cert());
    Activity a = activityWithChats();

    a.findViewById(R.id.menuApps).performClick();
    AlertDialog apps = ShadowAlertDialog.getLatestAlertDialog();
    assertNotNull(apps);
    apps.getListView().performItemClick(null, 0, 0);

    AlertDialog send = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(
        "the send list names the caller",
        Shadows.shadowOf(send).getTitle().toString().startsWith(CALLER + " may SEND"));
    assertEquals("and offers the chat the bot is in", 1, send.getListView().getCount());
    assertEquals(NAME, send.getListView().getItemAtPosition(0).toString());
    assertFalse("nothing is allowed until tapped", store.isChatSendGranted(CALLER, HANDLE));

    send.getListView().performItemClick(null, 0, 0);

    assertTrue("tapping the chat allows sending into it", store.isChatSendGranted(CALLER, HANDLE));
  }

  @Test
  public void nextOffersTheReadHalfOfTheSameChats() throws Exception {
    GrantsStore store = new GrantsStore(RuntimeEnvironment.application);
    store.recordSeen(CALLER, cert());
    Activity a = activityWithChats();

    a.findViewById(R.id.menuApps).performClick();
    ShadowAlertDialog.getLatestAlertDialog().getListView().performItemClick(null, 0, 0);
    AlertDialog send = ShadowAlertDialog.getLatestAlertDialog();
    send.getListView().performItemClick(null, 0, 0);

    send.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
    // A dialog button answers through the main looper's message queue, so the next dialog is only
    // built once the queue drains.
    Shadows.shadowOf(Looper.getMainLooper()).idle();

    AlertDialog recv = ShadowAlertDialog.getLatestAlertDialog();
    assertTrue(
        "the read list is titled with the prefix the app commands carry: "
            + Shadows.shadowOf(recv).getTitle(),
        Shadows.shadowOf(recv)
            .getTitle()
            .toString()
            .startsWith(CALLER + " may READ /caller commands from"));
    assertEquals(1, recv.getListView().getCount());
    assertFalse(store.isChatRecvGranted(CALLER, HANDLE));

    recv.getListView().performItemClick(null, 0, 0);

    assertTrue("tapping the chat allows reading from it", store.isChatRecvGranted(CALLER, HANDLE));
  }

  @Test
  public void theReadDialogSaysItsOwnWordWhenTheAppHasNoPrefix() {
    assertEquals("its", MainActivity.readScopeWords(""));
    assertEquals("the prefix it was given", "/given", MainActivity.readScopeWords("/given"));
  }
}
