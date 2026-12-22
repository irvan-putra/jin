package com.vanipy.jin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.robolectric.Shadows.shadowOf;

import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.os.Bundle;
import com.vanipy.jin.transport.GrantsStore;
import com.vanipy.jin.transport.JinProvider;
import com.vanipy.jin.transport.SyncLedger;
import com.vanipy.jin.transport.TransportContract;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowBinder;

/**
 * How the provider reads a caller's certificate: the modern signing info, the legacy signatures
 * field, and the API levels where only the legacy one exists. Each is a way the same question gets
 * asked, and each has to end in the same answer - a package and a certificate, or nothing at all.
 */
@RunWith(RobolectricTestRunner.class)
public class TransportCertTest {

  private static final int UID = 10123;
  private static final String PKG = "com.fake.caller";
  private static final byte[] CERT_BYTES = "cert-bytes-for-this-test".getBytes();

  private JinProvider provider;
  private GrantsStore grants;
  private String cert;

  @Before
  public void setUp() {
    provider = Robolectric.buildContentProvider(JinProvider.class).create().get();
    grants = new GrantsStore(RuntimeEnvironment.getApplication());
    RuntimeEnvironment.getApplication()
        .getSharedPreferences("transport_grants", 0)
        .edit()
        .clear()
        .commit();
    ShadowBinder.setCallingUid(UID);
    cert = SyncLedger.sha256Hex(CERT_BYTES);
  }

  private void install(PackageInfo pi) {
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(pi);
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
        .setPackagesForUid(UID, pi.packageName);
  }

  private static PackageInfo legacyOnly(String pkg, byte[] sigBytes) {
    PackageInfo pi = new PackageInfo();
    pi.packageName = pkg;
    pi.signatures = sigBytes == null ? null : new Signature[] {new Signature(sigBytes)};
    pi.signingInfo = null;
    return pi;
  }

  private Bundle capabilities() {
    return provider.call(TransportContract.M_CAPABILITIES, null, null);
  }

  @Test
  public void aCertificateReadFromTheLegacySignaturesFieldIsTheSameCaller() {
    install(legacyOnly(PKG, CERT_BYTES));
    grants.setEnabled(PKG, cert, true, "/x");

    Bundle r = capabilities();

    assertFalse("the caller is authenticated", r.getString(TransportContract.K_ERROR) != null);
    assertEquals(PKG, grants.seenApps().get(0).pkg);
    assertEquals("and pinned to the certificate it presented", cert, grants.seenApps().get(0).cert);
  }

  @Test
  public void aPackageWithNoCertificateAtAllIsNotACaller() {
    install(legacyOnly("com.no.cert", null));

    Bundle r = capabilities();

    assertFalse("no certificate, no caller", r.getBoolean(TransportContract.K_OK));
    assertEquals(TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
  }

  @Test
  public void aPackageTheSystemCannotDescribeIsNotACaller() {
    // The uid maps to a package the system has no record of at all.
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
        .setPackagesForUid(UID, "com.missing.app");

    Bundle r = capabilities();

    assertFalse(r.getBoolean(TransportContract.K_OK));
    assertEquals(TransportContract.E_NOT_AUTHORIZED, r.getString(TransportContract.K_ERROR));
  }

  /** A package that publishes its signers the way a modern Android package does. */
  private static PackageInfo withSigningInfo(String pkg, byte[] sigBytes) throws Exception {
    PackageInfo pi = new PackageInfo();
    pi.packageName = pkg;
    android.content.pm.SigningInfo signingInfo = new android.content.pm.SigningInfo();
    shadowOf(signingInfo).setSignatures(new Signature[] {new Signature(sigBytes)});
    pi.signingInfo = signingInfo;
    pi.signatures = null;
    return pi;
  }

  @Test
  public void aCertificateReadFromTheSigningInfoIsTheSameCaller() throws Exception {
    install(withSigningInfo(PKG, CERT_BYTES));
    grants.setEnabled(PKG, cert, true, "/x");

    Bundle r = capabilities();

    assertFalse("the caller is authenticated", r.getString(TransportContract.K_ERROR) != null);
    assertEquals("and pinned to the certificate it presented", cert, grants.seenApps().get(0).cert);
  }
}
