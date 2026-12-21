package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Bundle;
import com.vanipy.jin.transport.GrantsStore;
import com.vanipy.jin.transport.JinProvider;
import com.vanipy.jin.transport.TransportContract;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowBinder;

/**
 * The same auth boundary on an Android that predates signing details: the certificate comes from
 * the legacy signatures field, and a granted app is still recognised.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 27)
public class TransportProviderLegacyTest {

  private static final int UID = 10123;
  private static final String PKG = "com.fake.caller";
  private static final byte[] CERT_BYTES = "legacy-signature-bytes-for-this-test".getBytes();

  private JinProvider provider;
  private String cert;

  @Before
  public void setUp() {
    provider = Robolectric.buildContentProvider(JinProvider.class).create().get();
    android.content.Context ctx = RuntimeEnvironment.getApplication();
    ctx.getSharedPreferences("transport_grants", 0).edit().clear().commit();
    ctx.getSharedPreferences("transport_stage", 0).edit().clear().commit();
    cert = com.vanipy.jin.transport.SyncLedger.sha256Hex(CERT_BYTES);
    PackageInfo pi = new PackageInfo();
    pi.packageName = PKG;
    pi.signatures = new Signature[] {new Signature(CERT_BYTES)};
    PackageManager pm = ctx.getPackageManager();
    shadowOf(pm).installPackage(pi);
    shadowOf(pm).setPackagesForUid(UID, PKG);
    ShadowBinder.setCallingUid(UID);
  }

  @Test
  public void aGrantedAppIsRecognisedFromItsLegacySignature() {
    new GrantsStore(RuntimeEnvironment.getApplication()).setEnabled(PKG, cert, true, "/legacy");

    Bundle caps = provider.call(TransportContract.M_CAPABILITIES, null, null);

    assertTrue(caps.getBoolean(TransportContract.K_OK));
    assertTrue("the same app, verified the old way", caps.getBoolean(TransportContract.K_GRANTED));
    assertEquals("/legacy", caps.getString(TransportContract.K_PREFIX));
  }

  @Test
  public void aGrantPinnedToAnotherSignatureDoesNotMatch() {
    new GrantsStore(RuntimeEnvironment.getApplication())
        .setEnabled(
            PKG, "FCDE2B2EDBA56BF408601FB721FE9B5C338D10EE429EA04FAE5511B68FBF8FB9", true, "/x");

    Bundle caps = provider.call(TransportContract.M_CAPABILITIES, null, null);

    assertTrue(caps.getBoolean(TransportContract.K_OK));
    assertFalse(caps.getBoolean(TransportContract.K_GRANTED));
  }
}
