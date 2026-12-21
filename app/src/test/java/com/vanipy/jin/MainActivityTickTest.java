package com.vanipy.jin;

import static org.junit.Assert.assertEquals;

import android.app.Activity;
import android.widget.TextView;
import java.io.File;
import java.io.FileWriter;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * The screen follows the state on disk without being restarted.
 *
 * <p>The status tick re-reads the files the runtime writes every second and a half, which is how
 * the owner sees a bot that started, stopped or finished provisioning without touching the screen.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityTickTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  private static Activity activity() {
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static void writeState(String json) throws Exception {
    try (FileWriter w =
        new FileWriter(new File(RuntimeEnvironment.application.getFilesDir(), "bot_state.json"))) {
      w.write(json);
    }
  }

  private static void idle(long seconds) {
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        .idleFor(java.time.Duration.ofSeconds(seconds));
  }

  private static String title(Activity a) {
    return ((TextView) a.findViewById(R.id.statusTitle)).getText().toString();
  }

  @Test
  public void theScreenFollowsTheStateOnDiskWithoutBeingRestarted() throws Exception {
    Activity a = activity();
    assertEquals("Set up your bot", title(a));

    writeState("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    idle(2);

    assertEquals("the tick picked the new state up", "Bot account ready", title(a));
    new File(RuntimeEnvironment.application.getFilesDir(), "RUNNING").createNewFile();
    idle(2);
    assertEquals("and again when the bot starts", "Bot is running", title(a));
  }

  @Test
  public void aStateFileThatCannotBeReadIsNoAccount() throws Exception {
    writeState("not json at all");

    assertEquals("Set up your bot", title(activity()));
  }

  @Test
  public void anAccountWhoseAddressIsNullIsNoAccount() throws Exception {
    writeState("{\"provisioned\":true,\"bot_addr\":\"null\"}");

    assertEquals("Set up your bot", title(activity()));
  }
}
