package com.vanipy.jin;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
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

/**
 * The same screen on an Android that predates the version-code API: the version it shows comes from
 * the legacy field.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 27, qualifiers = "xxhdpi")
public class MainActivityOldAndroidTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  @Test
  public void theScreenOpensAndShowsItsVersion() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    assertNotNull(a.findViewById(R.id.versionText));
    assertTrue(
        "the version is read the old way and still shown: "
            + ((android.widget.TextView) a.findViewById(R.id.versionText)).getText(),
        ((android.widget.TextView) a.findViewById(R.id.versionText)).getText().length() > 0);

    // The battery disclosure runs on every version this app supports.
    a.findViewById(R.id.primaryButton).performClick();
    assertNotNull(
        "the disclosure is not skipped on an older Android",
        ShadowAlertDialog.getLatestAlertDialog());
  }
}
