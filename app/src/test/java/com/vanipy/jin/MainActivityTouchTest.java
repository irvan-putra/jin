package com.vanipy.jin;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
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

/**
 * The menu shortcut for a phone whose edge does not reach the drawer: hold still on the content and
 * the menu opens, but any scroll or lift cancels it.
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 32, qualifiers = "xxhdpi")
public class MainActivityTouchTest {

  private static final String FIXTURE_ADDR = "bot-fixture@chatmail.example";

  private Activity activity() throws Exception {
    File dir = RuntimeEnvironment.application.getFilesDir();
    try (FileWriter w = new FileWriter(new File(dir, "bot_state.json"))) {
      w.write("{\"provisioned\":true,\"bot_addr\":\"" + FIXTURE_ADDR + "\",\"chats\":{}}");
    }
    return Robolectric.buildActivity(MainActivity.class).setup().get();
  }

  private static void idle(long millis) {
    Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
  }

  /**
   * Drives the gesture listener itself. A dispatched event would first be offered to the scroll
   * view's children, so whether it ever reaches the listener depends on what sits under the finger;
   * the listener is what this test is about.
   */
  private static boolean touch(View v, int action, float x, float y) throws Exception {
    View.OnTouchListener listener = listenerOf(v);
    long now = SystemClock.uptimeMillis();
    return listener.onTouch(v, MotionEvent.obtain(now, now, action, x, y, 0));
  }

  private static View.OnTouchListener listenerOf(View v) throws Exception {
    java.lang.reflect.Field infoField = View.class.getDeclaredField("mListenerInfo");
    infoField.setAccessible(true);
    Object info = infoField.get(v);
    java.lang.reflect.Field touchField = info.getClass().getDeclaredField("mOnTouchListener");
    touchField.setAccessible(true);
    return (View.OnTouchListener) touchField.get(info);
  }

  private static boolean menuOpen(Activity a) {
    return ((DrawerLayout) a.findViewById(R.id.drawerLayout)).isDrawerOpen(GravityCompat.START);
  }

  @Test
  public void holdingStillOnTheContentOpensTheMenu() throws Exception {
    Activity a = activity();
    View scroll = a.findViewById(R.id.contentScroll);

    touch(scroll, MotionEvent.ACTION_DOWN, 10f, 10f);
    idle(2500);

    assertTrue("a hold that does not move opens the menu", menuOpen(a));
  }

  @Test
  public void scrollingCancelsTheHold() throws Exception {
    Activity a = activity();
    View scroll = a.findViewById(R.id.contentScroll);

    touch(scroll, MotionEvent.ACTION_DOWN, 10f, 10f);
    touch(scroll, MotionEvent.ACTION_MOVE, 300f, 300f);
    idle(700);

    assertFalse("a scroll is a scroll, not a menu request", menuOpen(a));
  }

  @Test
  public void liftingTheFingerCancelsTheHold() throws Exception {
    Activity a = activity();
    View scroll = a.findViewById(R.id.contentScroll);

    touch(scroll, MotionEvent.ACTION_DOWN, 10f, 10f);
    touch(scroll, MotionEvent.ACTION_UP, 10f, 10f);
    idle(700);

    assertFalse("a tap is a tap, not a menu request", menuOpen(a));
  }

  @Test
  public void anotherGestureDoesNothing() throws Exception {
    Activity a = activity();
    View scroll = a.findViewById(R.id.contentScroll);

    touch(scroll, MotionEvent.ACTION_SCROLL, 10f, 10f);
    idle(700);

    assertFalse("a gesture this shortcut does not know is ignored", menuOpen(a));
  }
}
