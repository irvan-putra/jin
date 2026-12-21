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
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * The notification permission: the bot keeps a permanent notification, so on the versions that ask,
 * the phone asks once when the screen opens.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33, qualifiers = "xxhdpi")
public class MainActivityNotificationTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  @Test
  public void openingTheScreenAsksForTheNotificationPermission() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }

    Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();

    org.robolectric.shadows.ShadowActivity.PermissionsRequest asked =
        Shadows.shadowOf(a).getLastRequestedPermission();
    assertNotNull("the app asks rather than staying silent", asked);
    assertTrue(
        "for the notification permission the permanent notification needs",
        java.util.Arrays.asList(asked.requestedPermissions)
            .contains(android.Manifest.permission.POST_NOTIFICATIONS));
  }
}
