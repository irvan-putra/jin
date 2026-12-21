package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.Intent;
import android.widget.EditText;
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

/** Pairing a Bidik capture device: what the dialog asks for and what a pairing leaves behind. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityPairTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";
  private static final String BIDIK = "bidik-device@relay.example";

  private Activity activity() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    new File(dir, "RUNNING").createNewFile();
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static EditText input(Activity a) {
    android.view.View message =
        ShadowAlertDialog.getLatestAlertDialog().findViewById(android.R.id.message);
    assertNotNull(message);
    return (EditText) ((android.view.ViewGroup) message.getParent()).getChildAt(1);
  }

  @Test
  public void pairingAsksForTheAddressAndWritesTheRequest() throws Exception {
    Activity a = activity();
    a.findViewById(R.id.menuPairBidik).performClick();

    assertNotNull("the dialog asks for an address", ShadowAlertDialog.getLatestAlertDialog());
    ShadowAlertDialog.getLatestAlertDialog()
        .getButton(DialogInterface.BUTTON_POSITIVE)
        .performClick();
    // Empty input: nothing is asked of the runtime.
    assertTrue(
        "an empty address pairs nothing",
        !new File(RuntimeEnvironment.application.getFilesDir(), "PAIR_BIDIK_REQ").exists());
  }

  @Test
  public void anAddressIsHandedToTheRuntimeInPairingMode() throws Exception {
    Activity a = activity();
    a.findViewById(R.id.menuPairBidik).performClick();
    EditText field = input(a);
    field.setText(BIDIK);

    ShadowAlertDialog.getLatestAlertDialog()
        .getButton(DialogInterface.BUTTON_POSITIVE)
        .performClick();

    File req = new File(RuntimeEnvironment.application.getFilesDir(), "PAIR_BIDIK_REQ");
    assertTrue("the address is left for the runtime", req.exists());
    assertEquals(BIDIK, new String(java.nio.file.Files.readAllBytes(req.toPath()), "UTF-8"));
    Intent svc =
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.application).getNextStartedService();
    assertNotNull("and the pairing mode is started", svc);
    assertEquals("pairbidik", svc.getStringExtra("mode"));
  }
}
