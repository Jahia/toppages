package org.jahia.modules.utils;

import org.junit.Test;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SafeUrlsTest {

    private static final Set<String> NONE = Collections.emptySet();

    private static boolean accepted(String url, Set<String> configuredHosts) {
        return !SafeUrls.validate(URI.create(url), configuredHosts).isPresent();
    }

    @Test
    public void publicHostsAreAccepted() {
        assertTrue(accepted("http://93.184.216.34/awstats.pl", NONE));
        assertTrue(accepted("https://8.8.8.8/awstats.pl", NONE));
        assertTrue(accepted("http://100.128.0.1/awstats.pl", NONE));
        assertTrue(accepted("http://172.32.0.1/awstats.pl", NONE));
        assertTrue(accepted("http://[2001:4860:4860::8888]/awstats.pl", NONE));
    }

    @Test
    public void privateNetworkAddressesAreReservedToConfiguredHosts() {
        String[] hosts = {"10.20.30.40", "172.16.5.6", "172.31.255.1", "192.168.1.10", "100.64.0.1",
                "100.127.255.254"};
        for (String host : hosts) {
            String url = "http://" + host + "/awstats.pl";
            assertFalse(url, accepted(url, NONE));
            assertTrue(url, accepted(url, Collections.singleton(host)));
        }
        assertFalse(accepted("http://[fd12:3456::1]/awstats.pl", NONE));
        assertFalse(accepted("http://[fc00::1]/awstats.pl", NONE));
        assertTrue(accepted("http://[fd12:3456::1]/awstats.pl", Collections.singleton("[fd12:3456::1]")));
    }

    @Test
    public void configuredHostsKeepTheOtherRules() {
        assertFalse(accepted("http://127.0.0.1/awstats.pl", Collections.singleton("127.0.0.1")));
        assertFalse(accepted("http://169.254.10.10/awstats.pl", Collections.singleton("169.254.10.10")));
        assertFalse(accepted("ftp://10.20.30.40/awstats.pl", Collections.singleton("10.20.30.40")));
    }

    @Test
    public void resolverHandsOutTheCheckedAddresses() throws UnknownHostException {
        InetAddress[] addresses = SafeUrls.dnsResolver(Collections.singleton("10.20.30.40")).resolve("10.20.30.40");
        assertArrayEquals(InetAddress.getAllByName("10.20.30.40"), addresses);
        assertEquals(1, SafeUrls.dnsResolver(NONE).resolve("93.184.216.34").length);
    }

    @Test
    public void resolverAppliesTheSameRules() {
        try {
            SafeUrls.dnsResolver(NONE).resolve("192.168.1.10");
            fail("192.168.1.10 resolved without a configured host");
        } catch (UnknownHostException e) {
            assertTrue(e.getMessage().contains("192.168.1.10"));
        }
    }

    @Test
    public void hostOfIgnoresCase() {
        assertEquals("stats.example.org", SafeUrls.hostOf("https://Stats.Example.ORG:8443/awstats.pl?config=www"));
        assertNull(SafeUrls.hostOf("Global Configuration"));
        assertNull(SafeUrls.hostOf("/relative/path.html"));
        assertNull(SafeUrls.hostOf(null));
    }

    @Test
    public void hasHostInComparesHostsOnly() {
        Set<String> hosts = Collections.singleton("stats.example.org");
        assertTrue(SafeUrls.hasHostIn("http://STATS.example.org/awstats.pl", hosts));
        assertTrue(SafeUrls.hasHostIn("https://stats.example.org:8443/other.pl", hosts));
        assertFalse(SafeUrls.hasHostIn("http://www.example.net/awstats.pl", hosts));
        assertFalse(SafeUrls.hasHostIn("http://stats.example.org.example.net/awstats.pl", hosts));
        assertFalse(SafeUrls.hasHostIn("not a url", hosts));
    }
}
