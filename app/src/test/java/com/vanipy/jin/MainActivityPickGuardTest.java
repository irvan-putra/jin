package com.vanipy.jin;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import java.io.File;
import java.io.FileWriter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowToast;

/** What the publish picker does when it comes back with nothing to publish. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityPickGuardTest {

  private static final int REQ_PICK_XDC = 43;

  private MainActivity activity() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"bot-fixture@chatmail.example\",\"chats\":{}}");
    }
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  @Test
  public void anotherRequestCodeIsNotOurs() throws Exception {
    MainActivity a = activity();

    a.onActivityResult(REQ_PICK_XDC + 1, Activity.RESULT_OK, new Intent());

    assertNull("an unrelated result publishes nothing", ShadowToast.getTextOfLatestToast());
  }

  @Test
  public void aCancelledPickPublishesNothing() throws Exception {
    MainActivity a = activity();

    a.onActivityResult(REQ_PICK_XDC, Activity.RESULT_CANCELED, null);

    assertNull("backing out of the picker says nothing", ShadowToast.getTextOfLatestToast());
  }

  @Test
  public void aPickWithNoFilePublishesNothing() throws Exception {
    MainActivity a = activity();

    a.onActivityResult(REQ_PICK_XDC, Activity.RESULT_OK, new Intent());

    assertNull("a result carrying no file says nothing", ShadowToast.getTextOfLatestToast());
  }

  @Test
  public void aPickNobodyCanReadSaysSo() throws Exception {
    MainActivity a = activity();
    Intent data = new Intent();
    data.setData(Uri.parse("content://com.nobody.serves.this/thing.xdc"));

    a.onActivityResult(REQ_PICK_XDC, Activity.RESULT_OK, data);

    String toast = ShadowToast.getTextOfLatestToast();
    assertTrue(
        "an unreadable pick is reported instead of silently dropped: " + toast,
        toast != null && toast.startsWith("Could not read the picked file:"));
  }

  @Test
  public void anOkResultWithNoIntentAtAllPublishesNothing() throws Exception {
    MainActivity a = activity();

    a.onActivityResult(REQ_PICK_XDC, Activity.RESULT_OK, null);

    assertNull("an OK with nothing in it says nothing", ShadowToast.getTextOfLatestToast());
  }
}
