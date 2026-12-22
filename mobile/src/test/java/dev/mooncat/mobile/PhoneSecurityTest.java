package dev.mooncat.mobile;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PhoneSecurityTest {
    @Test public void pairingAcceptsOnlyCanonicalPrivateLanAddresses() {
        for (String host : new String[]{"10.0.0.7", "192.168.2.3", "172.31.0.9"}) {
            assertTrue(host, PhoneTvLink.privateIpv4(host));
        }
        for (String host : new String[]{"127.0.0.1", "192.168.001.1", "172.32.0.9", "10.0.0.256", "8.8.8.8", "example.com"}) {
            assertFalse(host, PhoneTvLink.privateIpv4(host));
        }
    }

    @Test public void providerRejectsCredentialedOrCleartextLinks() {
        assertNotNull(PhoneSourceProvider.safeHttps("https://provider.example/folder/video.mp4"));
        assertNull(PhoneSourceProvider.safeHttps("http://provider.example/video.mp4"));
        assertNull(PhoneSourceProvider.safeHttps("https://user:password@provider.example/video.mp4"));
        assertNull(PhoneSourceProvider.safeHttps("https://127.0.0.1/video.mp4"));
        assertNull(PhoneSourceProvider.safeHttps("https://provider.local/video.mp4"));
    }
}
