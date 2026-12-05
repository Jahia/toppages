package org.jahia.modules.utils;

import org.apache.http.conn.DnsResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Allow-list for every outbound URL this module fetches.
 *
 * <p>The module fetches two kinds of URL, both ultimately supplied by a user: the AWStats report
 * URL (global configuration or the per-node {@code overrideConfig} override) and, when
 * {@code titleFromHTML} is set, every link found inside that remote report. Both must go through
 * {@link #validate(URI)} before a request is issued.
 *
 * <p>What is blocked, and why:
 * <ul>
 *   <li>any scheme other than {@code http} / {@code https} — {@code file:}, {@code jar:} and
 *       friends turn a report URL into a local file read;</li>
 *   <li>loopback addresses — services bound to localhost are never meant to be reachable;</li>
 *   <li>link-local addresses — this is what stops {@code http://169.254.169.254/} cloud
 *       metadata credential theft;</li>
 *   <li>wildcard/any-local and multicast addresses.</li>
 * </ul>
 *
 * <p>Private-network addresses ({@code 10/8}, {@code 172.16/12}, {@code 192.168/16},
 * {@code 100.64/10} and {@code fc00::/7}) are reachable only through a configured host: AWStats is
 * normally hosted on an internal statistics host, and the hosts of the report configurations an
 * administrator saved are passed in as {@code configuredHosts}.
 *
 * <p>The HTTP client applies the same rules again when it connects, through
 * {@link #dnsResolver(Set)}, so the addresses it connects to are the ones that were checked.
 */
public final class SafeUrls {

    private static final Logger logger = LoggerFactory.getLogger(SafeUrls.class);

    private static final Set<String> ALLOWED_SCHEMES =
            Collections.unmodifiableSet(new HashSet<>(Arrays.asList("http", "https")));

    /** A link target the browser may safely be handed as an {@code href}. */
    private static final Pattern ABSOLUTE_HTTP_URL = Pattern.compile("^https?://\\S+$", Pattern.CASE_INSENSITIVE);

    private SafeUrls() {
        // utility class
    }

    /**
     * Check a URI against the allow-list, with no configured host.
     *
     * @param uri the URI about to be fetched
     * @return an empty Optional when the URI may be fetched, otherwise the reason it was rejected
     */
    public static Optional<String> validate(URI uri) {
        return validate(uri, Collections.<String>emptySet());
    }

    /**
     * Check a URI against the allow-list.
     *
     * @param uri             the URI about to be fetched
     * @param configuredHosts lower-case host names that may resolve to a private-network address
     * @return an empty Optional when the URI may be fetched, otherwise the reason it was rejected
     */
    public static Optional<String> validate(URI uri, Set<String> configuredHosts) {
        if (uri == null) {
            return Optional.of("No URL supplied");
        }

        String scheme = uri.getScheme();
        if (scheme == null || !ALLOWED_SCHEMES.contains(scheme.toLowerCase(Locale.ROOT))) {
            return Optional.of("Only http and https URLs are allowed, received: " + scheme);
        }

        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) {
            return Optional.of("The URL has no host");
        }

        try {
            resolveAllowed(host, configuredHosts);
        } catch (UnknownHostException e) {
            logger.debug("Refused host {}", host, e);
            return Optional.of(e.getMessage());
        }

        return Optional.empty();
    }

    /**
     * A resolver for the HTTP client that only hands out addresses {@link #validate(URI, Set)}
     * accepts for the same host.
     */
    public static DnsResolver dnsResolver(final Set<String> configuredHosts) {
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                return resolveAllowed(host, configuredHosts);
            }
        };
    }

    /**
     * @return the lower-case host of {@code url}, or null when it is not a URL with a host
     */
    public static String hostOf(String url) {
        if (url == null) {
            return null;
        }
        try {
            String host = new URI(url.trim()).getHost();
            return host == null || host.isEmpty() ? null : host.toLowerCase(Locale.ROOT);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /**
     * @return whether the host of {@code url} is one of {@code hosts}
     */
    public static boolean hasHostIn(String url, Set<String> hosts) {
        String host = hostOf(url);
        return host != null && hosts != null && hosts.contains(host);
    }

    private static InetAddress[] resolveAllowed(String host, Set<String> configuredHosts) throws UnknownHostException {
        final InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new UnknownHostException("Unable to resolve host: " + host);
        }

        boolean configured = configuredHosts != null && configuredHosts.contains(host.toLowerCase(Locale.ROOT));
        for (InetAddress address : addresses) {
            if (isBlocked(address) || (!configured && isPrivateNetwork(address))) {
                logger.warn("Rejected an outbound request to {} ({})", host, address.getHostAddress());
                throw new UnknownHostException("The host " + host + " resolves to an address that is not allowed");
            }
        }
        return addresses;
    }

    /**
     * Whether a value read out of a remote document may be used as a link target in a rendered page.
     * Only absolute http(s) URLs qualify; anything else (javascript:, data:, relative paths) does not.
     */
    public static boolean isSafeLinkTarget(String url) {
        return url != null && ABSOLUTE_HTTP_URL.matcher(url).matches();
    }

    private static boolean isBlocked(InetAddress address) {
        return address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isAnyLocalAddress()
                || address.isMulticastAddress();
    }

    private static boolean isPrivateNetwork(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = bytes[0] & 0xff;
            int second = bytes[1] & 0xff;
            return address.isSiteLocalAddress() || (first == 100 && second >= 64 && second <= 127);
        }
        if (address instanceof Inet6Address) {
            return address.isSiteLocalAddress() || (bytes[0] & 0xfe) == 0xfc;
        }
        return false;
    }
}
