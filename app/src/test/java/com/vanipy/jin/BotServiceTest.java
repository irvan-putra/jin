package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Notification;
import android.content.Intent;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;

/**
 * The service that keeps the bot alive: what it says it is doing, which mode a restart resumes, and
 * what it leaves behind when it stops.
 *
 * <p>The python worker itself is not driven here - it needs the bundled interpreter - but
 * everything the service decides before handing over to it is.
 */
@RunWith(RobolectricTestRunner.class)
public class BotServiceTest {

  private static ServiceController<BotService> controller() {
    return Robolectric.buildService(BotService.class).create();
  }

  private static String label(BotService service) {
    Notification n = shadowOf(service).getLastForegroundNotification();
    return n.extras.getString(Notification.EXTRA_TEXT);
  }

  private static Intent mode(String value) {
    Intent i = new Intent(RuntimeEnvironment.getApplication(), BotService.class);
    i.putExtra("mode", value);
    return i;
  }

  @Test
  public void aModeFromTheIntentIsRememberedAndSaidOutLoud() {
    BotService service = controller().get();

    assertEquals(
        "the service stays sticky",
        android.app.Service.START_STICKY,
        service.onStartCommand(mode("live"), 0, 1));

    assertEquals(
        "the mode is remembered for the next start",
        "live",
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("bot", 0)
            .getString("last_mode", ""));
    assertEquals("tindak delivery bot running", label(service));
  }

  @Test
  public void aRestartWithNoIntentResumesTheLastMode() {
    RuntimeEnvironment.getApplication()
        .getSharedPreferences("bot", 0)
        .edit()
        .putString("last_mode", "syncfixture")
        .apply();
    BotService service = controller().get();

    service.onStartCommand(null, 0, 1);

    assertEquals("offline transport fixture running", label(service));
  }

  @Test
  public void noModeAnywhereMeansValidation() {
    BotService service = controller().get();

    service.onStartCommand(new Intent(), 0, 1);

    assertEquals("offline validation running", label(service));
  }

  @Test
  public void eachModeSaysWhatItIsDoing() {
    BotService service = controller().get();

    service.onStartCommand(mode("provision"), 0, 1);
    assertEquals("creating bot account", label(service));

  }

  @Test
  public void aModeNobodyNamedStillRuns() {
    BotService service = controller().get();

    service.onStartCommand(mode("somethingelse"), 0, 1);

    assertEquals("offline validation running", label(service));
  }

  @Test
  public void startingClearsAStopFlagLeftByTheLastShutdown() throws Exception {
    File stop = new File(RuntimeEnvironment.getApplication().getFilesDir(), "STOP");
    java.io.FileWriter w = new java.io.FileWriter(stop);
    w.write("stop");
    w.close();
    BotService service = controller().get();

    service.onStartCommand(mode("validate"), 0, 1);

    assertFalse("a stale stop flag would kill the new worker", stop.exists());
  }

  @Test
  public void stoppingAsksTheRuntimeToStopAndLeavesTheFlag() throws Exception {
    ServiceController<BotService> c = controller();
    BotService service = c.get();
    File stop = new File(RuntimeEnvironment.getApplication().getFilesDir(), "STOP");
    assertFalse("nothing has asked the runtime to stop yet", stop.exists());

    c.destroy();

    assertTrue("the runtime is asked to stop", stop.exists());
    assertNull("and nothing binds to it", service.onBind(new Intent()));
  }

  @Test
  public void aStopFlagThatCannotBeWrittenDoesNotStopTheShutdown() throws Exception {
    ServiceController<BotService> c = controller();
    BotService service = c.get();
    service.writer =
        (f, append) -> {
          throw new java.io.IOException("no space left");
        };

    c.destroy();

    assertFalse(
        "nothing is left behind that would stop the next run",
        new File(RuntimeEnvironment.application.getFilesDir(), "STOP").exists());
  }

  @Test
  public void aStaleStopFlagThatCannotBeDeletedDoesNotStopTheStart() {
    BotService service = controller().get();
    service.deleter =
        f -> {
          throw new IllegalStateException("busy");
        };

    assertEquals(
        "the service still stays sticky", android.app.Service.START_STICKY,
        service.onStartCommand(mode("live"), 0, 1));
  }

  @Test
  public void aWorkerThatIsStillAliveIsNotStartedTwice() throws Exception {
    BotService service = controller().get();
    java.lang.reflect.Field f = BotService.class.getDeclaredField("worker");
    f.setAccessible(true);
    Thread alive = new Thread(() -> {
      try {
        Thread.sleep(5000);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    });
    alive.start();
    f.set(service, alive);
    try {
      service.onStartCommand(mode("live"), 0, 1);
      assertSame("the worker that was already running is the one still there", alive, f.get(service));
    } finally {
      alive.interrupt();
    }
  }


  @Test
  public void aWorkerThatHasDiedIsReplaced() throws Exception {
    BotService service = controller().get();
    java.lang.reflect.Field f = BotService.class.getDeclaredField("worker");
    f.setAccessible(true);
    Thread dead = new Thread(() -> {});
    dead.start();
    dead.join(2000);
    f.set(service, dead);

    service.onStartCommand(mode("live"), 0, 1);

    assertNotSame("a worker that has finished is replaced", dead, f.get(service));
  }

  @Test
  public void aWorkerThatFailsSaysSoInTheLog() throws Exception {
    BotService service = controller().get();
    service.workerBody =
        mode -> {
          throw new IllegalStateException("the interpreter refused to start");
        };

    service.onStartCommand(mode("live"), 0, 1);

    File log = new File(RuntimeEnvironment.application.getFilesDir(), "bot.log");
    long deadline = System.currentTimeMillis() + 5000;
    while (System.currentTimeMillis() < deadline && !(log.exists() && log.length() > 0)) {
      Thread.sleep(50);
    }
    assertTrue(
        "the worker's failure is written down instead of vanishing",
        log.exists() && log.length() > 0);
  }

  @Test
  public void aWorkerFailureThatCannotBeLoggedIsStillSwallowed() throws Exception {
    BotService service = controller().get();
    service.workerBody =
        mode -> {
          throw new IllegalStateException("the interpreter refused to start");
        };
    service.writer =
        (f, append) -> {
          throw new java.io.IOException("no space left");
        };

    service.onStartCommand(mode("live"), 0, 1);

    // Nothing to assert beyond the service still answering: the failure that could not be written
    // down must not take the service with it.
    assertEquals(
        android.app.Service.START_STICKY, service.onStartCommand(mode("live"), 0, 1));
  }
}
