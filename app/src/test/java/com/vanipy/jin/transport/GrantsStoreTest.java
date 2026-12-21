package com.vanipy.jin.transport;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/**
 * The grant store: default off, pinned to the caller's certificate, scoped per chat, and mirrored
 * to a file the python runtime reads.
 */
@RunWith(RobolectricTestRunner.class)
public class GrantsStoreTest {

  private static final String PKG = "com.fake.caller";
  private static final String CERT = "AABBCC";
  private static final String OTHER_CERT = "DDEEFF";

  private Application app;
  private GrantsStore grants;

  @Before
  public void setUp() {
    app = RuntimeEnvironment.getApplication();
    grants = new GrantsStore(app);
  }

  private static String mirrorText(Application app) throws Exception {
    File mirror = new File(app.getFilesDir(), "SYNC_GRANTS");
    byte[] buf = new byte[(int) mirror.length()];
    try (FileInputStream in = new FileInputStream(mirror)) {
      int off = 0;
      while (off < buf.length) {
        int n = in.read(buf, off, buf.length - off);
        if (n <= 0) break;
        off += n;
      }
    }
    return new String(buf, "UTF-8");
  }

  @Test
  public void nothingIsAuthorizedUntilAGrantSaysSo() {
    assertFalse("no grant, no access", grants.isAuthorized(PKG, CERT));
    assertFalse("no grant, no send", grants.isChatSendGranted(PKG, "chat-1"));
    assertFalse("no grant, no receive", grants.isChatRecvGranted(PKG, "chat-1"));
    assertEquals("no grant, no prefix", "", grants.prefixFor(PKG));
    assertTrue("no grant, no chats", grants.grantedChats(PKG, "send").isEmpty());
  }

  @Test
  public void aGrantIsPinnedToTheCertificateItWasMadeFor() {
    grants.setEnabled(PKG, CERT, true, "jin");

    assertTrue("the app it was granted to", grants.isAuthorized(PKG, CERT));
    assertFalse("a different certificate is a different app", grants.isAuthorized(PKG, OTHER_CERT));
    assertEquals("the prefix it was given", "jin", grants.prefixFor(PKG));
  }

  @Test
  public void revokingAGrantTakesTheAccessWithIt() {
    grants.setEnabled(PKG, CERT, true, "jin");
    grants.setEnabled(PKG, CERT, false, null);

    assertFalse("revoked", grants.isAuthorized(PKG, CERT));
    assertEquals("and the prefix it kept is still reported", "jin", grants.prefixFor(PKG));
  }

  @Test
  public void aChatScopeIsPerChatAndPerDirection() {
    grants.setEnabled(PKG, CERT, true, "");
    grants.setChatScope(PKG, "chat-1", "send", true);
    grants.setChatScope(PKG, "chat-1", "recv", true);
    grants.setChatScope(PKG, "chat-2", "send", true);

    assertTrue("send to chat-1", grants.isChatSendGranted(PKG, "chat-1"));
    assertTrue("receive from chat-1", grants.isChatRecvGranted(PKG, "chat-1"));
    assertFalse("nothing received from chat-2", grants.isChatRecvGranted(PKG, "chat-2"));
    assertEquals("the send list", 2, grants.grantedChats(PKG, "send").size());
    assertEquals("the receive list", 1, grants.grantedChats(PKG, "recv").size());
  }

  @Test
  public void clearingBothDirectionsTakesTheChatOffTheGrant() {
    grants.setEnabled(PKG, CERT, true, "");
    grants.setChatScope(PKG, "chat-1", "send", true);
    grants.setChatScope(PKG, "chat-1", "send", false);

    assertFalse("send cleared", grants.isChatSendGranted(PKG, "chat-1"));
    assertTrue(
        "and the chat is gone rather than left empty", grants.grantedChats(PKG, "send").isEmpty());
  }

  @Test
  public void aScopeChangeOnAnAppWithNoGrantChangesNothing() {
    grants.setChatScope(PKG, "chat-1", "send", true);

    assertFalse("no grant to scope", grants.isChatSendGranted(PKG, "chat-1"));
  }

  @Test
  public void aLegacySingleScopeEntryCountsAsSendOnly() throws Exception {
    prefs()
        .edit()
        .putString(
            "grant." + PKG,
            "{\"enabled\":true,\"cert\":\"" + CERT + "\",\"chats\":{\"chat-1\":true}}")
        .apply();

    assertTrue("the old shape still sends", grants.isChatSendGranted(PKG, "chat-1"));
    assertFalse("and never receives", grants.isChatRecvGranted(PKG, "chat-1"));
    assertEquals("it appears in the send list", 1, grants.grantedChats(PKG, "send").size());
    assertTrue("and not in the receive list", grants.grantedChats(PKG, "recv").isEmpty());
  }

  @Test
  public void aGrantThatCannotBeParsedIsNoGrant() {
    prefs().edit().putString("grant." + PKG, "not json").apply();

    assertFalse("nothing readable, nothing granted", grants.isAuthorized(PKG, CERT));
    assertEquals("and no prefix", "", grants.prefixFor(PKG));
  }

  @Test
  public void theMirrorThePythonSideReadsCarriesTheGrantsAndTheirScopes() throws Exception {
    grants.setEnabled(PKG, CERT, true, "jin");
    grants.setChatScope(PKG, "chat-1", "send", true);
    grants.setChatScope(PKG, "chat-1", "recv", true);

    JSONObject root = new JSONObject(mirrorText(app));
    JSONObject entry = root.getJSONObject(PKG);
    assertTrue("enabled", entry.getBoolean("enabled"));
    assertEquals("prefix", "jin", entry.getString("prefix"));
    JSONArray send = entry.getJSONArray("chats_send");
    JSONArray recv = entry.getJSONArray("chats_recv");
    assertEquals("one chat can send", 1, send.length());
    assertEquals("chat-1", send.getString(0));
    assertEquals("and receive", 1, recv.length());
    assertEquals("chat-1", recv.getString(0));
  }

  @Test
  public void aMirrorThatCannotBeWrittenLeavesNoHalfFile() throws Exception {
    // The mirror's own path is a directory, so the rename cannot land.
    assertTrue(new File(app.getFilesDir(), "SYNC_GRANTS").mkdirs());

    grants.setEnabled(PKG, CERT, true, "jin");

    assertFalse(
        "the temporary file was cleaned up",
        new File(app.getFilesDir(), "SYNC_GRANTS.tmp").exists());
    assertTrue("and the grant itself is still recorded", grants.isAuthorized(PKG, CERT));
  }

  @Test
  public void aMirrorThatCannotEvenStartIsSwallowed() throws Exception {
    assertTrue(new File(app.getFilesDir(), "SYNC_GRANTS.tmp").mkdirs());

    grants.setEnabled(PKG, CERT, true, "jin");

    assertTrue(
        "the grant is recorded even though the mirror could not be written",
        grants.isAuthorized(PKG, CERT));
  }

  @Test
  public void seeingAnAppTwiceUpdatesItRatherThanListingItTwice() {
    grants.recordSeen(PKG, CERT);
    List<GrantsStore.SeenApp> first = grants.seenApps();
    assertEquals("one app seen", 1, first.size());
    assertEquals(PKG, first.get(0).pkg);
    assertEquals(CERT, first.get(0).cert);
    assertTrue("with a first-seen time", first.get(0).firstSeen > 0);

    grants.recordSeen(PKG, CERT);

    List<GrantsStore.SeenApp> again = grants.seenApps();
    assertEquals("still one app", 1, again.size());
    assertTrue("seen again later", again.get(0).lastSeen >= first.get(0).firstSeen);
  }

  @Test
  public void aSecondCertificateIsASecondEntry() {
    grants.recordSeen(PKG, CERT);
    grants.recordSeen(PKG, OTHER_CERT);

    assertEquals(
        "the same package on a different certificate is its own entry",
        2,
        grants.seenApps().size());
  }

  @Test
  public void aSeenAppIsEnabledOnlyWhenItsGrantNamesTheCertificateItWasSeenWith() {
    grants.recordSeen(PKG, CERT);

    List<GrantsStore.SeenApp> ungranted = grants.seenApps();
    assertFalse("no grant yet", ungranted.get(0).enabled);
    assertEquals("and no prefix", "", ungranted.get(0).prefix);

    grants.setEnabled(PKG, OTHER_CERT, true, "other");
    assertFalse(
        "a grant for another certificate does not enable this one",
        grants.seenApps().get(0).enabled);

    grants.setEnabled(PKG, CERT, true, "jin");
    List<GrantsStore.SeenApp> granted = grants.seenApps();
    assertTrue("the certificate it was granted for", granted.get(0).enabled);
    assertEquals("with its prefix", "jin", granted.get(0).prefix);
  }

  @Test
  public void aSeenListThatCannotBeParsedReadsAsEmptyAndSwallowsTheWrite() {
    prefs().edit().putString("seen", "not json").apply();

    assertTrue("nothing readable, nothing listed", grants.seenApps().isEmpty());
    grants.recordSeen(PKG, CERT);
    assertTrue("and a write against a broken list records nothing", grants.seenApps().isEmpty());
  }

  @Test
  public void theMirrorLeavesOutAGrantItCannotRead() throws Exception {
    prefs().edit().putString("grant.broken", "not json").apply();

    grants.setEnabled(PKG, CERT, true, "jin");

    JSONObject root = new JSONObject(mirrorText(app));
    assertTrue("the readable grant is in the mirror", root.has(PKG));
    assertFalse("the unreadable one is not", root.has("broken"));
  }

  @Test
  public void theMirrorCarriesALegacyChatAsSendOnlyAndAGrantWithNoChatsAtAll() throws Exception {
    prefs()
        .edit()
        .putString(
            "grant." + PKG,
            "{\"enabled\":true,\"cert\":\"" + CERT + "\",\"chats\":{\"chat-1\":true}}")
        .putString("grant.nochats", "{\"enabled\":true,\"cert\":\"" + CERT + "\"}")
        .apply();

    grants.setEnabled("trigger", CERT, true, "");

    JSONObject root = new JSONObject(mirrorText(app));
    JSONArray send = root.getJSONObject(PKG).getJSONArray("chats_send");
    assertEquals("the legacy chat is send-only", 1, send.length());
    assertEquals("chat-1", send.getString(0));
    assertEquals(
        "and it is not a receive", 0, root.getJSONObject(PKG).getJSONArray("chats_recv").length());
    assertEquals(
        "a grant with no chats object mirrors empty lists",
        0,
        root.getJSONObject("nochats").getJSONArray("chats_send").length());
  }

  @Test
  public void seeingADifferentPackageLeavesTheFirstOneAlone() {
    grants.recordSeen(PKG, CERT);
    grants.recordSeen("com.other", CERT);

    assertEquals("two packages, two entries", 2, grants.seenApps().size());
  }

  @Test
  public void aScopeChangeOnAGrantWithNoChatsObjectStartsOne() throws Exception {
    prefs()
        .edit()
        .putString("grant." + PKG, "{\"enabled\":true,\"cert\":\"" + CERT + "\"}")
        .apply();

    grants.setChatScope(PKG, "chat-1", "recv", true);

    assertTrue(
        "the scope lands on a grant that had no chats", grants.isChatRecvGranted(PKG, "chat-1"));
  }

  @Test
  public void aGrantUpdateJsonCannotHoldIsNotWritten() {
    GrantsStore refusing =
        new GrantsStore(app) {
          @Override
          Object updatedValue() {
            return Double.NaN;
          }
        };

    refusing.setEnabled(PKG, CERT, true, "jin");

    assertFalse("nothing was recorded", refusing.isAuthorized(PKG, CERT));
  }

  @Test
  public void aScopeChangeJsonCannotHoldIsNotWritten() {
    grants.setEnabled(PKG, CERT, true, "");
    GrantsStore refusing =
        new GrantsStore(app) {
          @Override
          Object updatedValue() {
            return Double.NaN;
          }
        };

    refusing.setChatScope(PKG, "chat-1", "send", true);

    assertFalse("the scope was not applied", grants.isChatSendGranted(PKG, "chat-1"));
  }

  @Test
  public void aLegacyChatThatIsTurnedOffIsNotListedOrMirrored() throws Exception {
    prefs()
        .edit()
        .putString(
            "grant." + PKG,
            "{\"enabled\":true,\"cert\":\""
                + CERT
                + "\",\"chats\":{\"chat-1\":true,\"chat-2\":false}}")
        .apply();

    assertFalse("a chat marked off is not send-granted", grants.isChatSendGranted(PKG, "chat-2"));
    assertEquals(
        "and the send list holds only the one that is on",
        1,
        grants.grantedChats(PKG, "send").size());

    grants.setEnabled("trigger", CERT, true, "");
    JSONObject mirrored = new JSONObject(mirrorText(app)).getJSONObject(PKG);
    assertEquals(
        "the mirror holds only the one that is on",
        1,
        mirrored.getJSONArray("chats_send").length());
  }

  @Test
  public void aSeenAppWithATurnedOffGrantIsNotEnabled() {
    grants.recordSeen(PKG, CERT);
    grants.setEnabled(PKG, CERT, false, "jin");

    assertFalse("the certificate matches but the grant is off", grants.seenApps().get(0).enabled);
  }

  private android.content.SharedPreferences prefs() {
    return app.getSharedPreferences("transport_grants", Context.MODE_PRIVATE);
  }

  @Test
  public void reEnablingAGrantPutsItsChatsBackInTheListing() {
    grants.setEnabled(PKG, CERT, true, "");
    grants.setChatScope(PKG, "chat-1", "send", true);
    grants.setEnabled(PKG, CERT, false, null);
    assertTrue("off: nothing listed", grants.grantedChats(PKG, "send").isEmpty());

    grants.setEnabled(PKG, CERT, true, null);

    assertEquals("on again: the scope is still there", 1, grants.grantedChats(PKG, "send").size());
  }

  @Test
  public void aGrantWithNoChatsObjectGrantsNoChat() throws Exception {
    prefs()
        .edit()
        .putString("grant." + PKG, "{\"enabled\":true,\"cert\":\"" + CERT + "\"}")
        .apply();

    assertTrue("authorized as an app", grants.isAuthorized(PKG, CERT));
    assertFalse("but no chat is scoped", grants.isChatSendGranted(PKG, "chat-1"));
    assertTrue("so the send list is empty", grants.grantedChats(PKG, "send").isEmpty());
  }

  @Test
  public void aDisabledGrantGrantsNoChatAndListsNoneEither() throws Exception {
    prefs()
        .edit()
        .putString(
            "grant." + PKG,
            "{\"enabled\":false,\"cert\":\"" + CERT + "\",\"chats\":{\"chat-1\":{\"send\":true}}}")
        .apply();

    assertFalse("disabled", grants.isChatSendGranted(PKG, "chat-1"));
    assertTrue(
        "a turned-off grant lists no chats, so the list cannot say granted about a revoked grant",
        grants.grantedChats(PKG, "send").isEmpty());
  }
}
