package io.github.joeyzhou.omi.sink;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Blocks SSRF targets (non-HTTP schemes, userinfo smuggling, loopback, RFC1918 LAN, CGNAT,
 * link-local/cloud metadata, and IPv4-mapped IPv6) unless private targets are explicitly opted in.
 */
public class SsrfGuard {

    private final boolean allowPrivateUrls;
    private final HostResolver hostResolver;

    public SsrfGuard(boolean allowPrivateUrls) {
        this(allowPrivateUrls, InetAddress::getAllByName);
    }

    public SsrfGuard(boolean allowPrivateUrls, HostResolver hostResolver) {
        this.allowPrivateUrls = allowPrivateUrls;
        this.hostResolver = hostResolver;
    }

    public URI validate(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("Webhook URL must not be empty");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Malformed webhook URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("Only http and https webhook URLs are allowed");
        }
        if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isBlank()) {
            throw new IllegalArgumentException("Webhook URL must not contain embedded credentials");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Webhook URL must include a valid host");
        }

        if (!allowPrivateUrls) {
            String normalizedHost = host.toLowerCase(Locale.ROOT);
            if (normalizedHost.equals("localhost")
                    || normalizedHost.endsWith(".localhost")
                    || normalizedHost.equals("localhost.localdomain")
                    || normalizedHost.equals("metadata.google.internal")) {
                throw new IllegalArgumentException("Blocked local or metadata webhook host: " + host);
            }
            InetAddress[] resolved;
            try {
                resolved = hostResolver.resolve(host);
            } catch (UnknownHostException ex) {
                throw new IllegalArgumentException("Cannot resolve webhook host: " + host);
            }
            if (resolved == null || resolved.length == 0) {
                throw new IllegalArgumentException("Cannot resolve webhook host: " + host);
            }
            for (InetAddress address : resolved) {
                if (isBlockedAddress(address)) {
                    throw new IllegalArgumentException("Blocked private or restricted webhook address for host: " + host);
                }
            }
        }
        return uri;
    }

    static boolean isBlockedAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isMulticastAddress()
                || address.isSiteLocalAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4) {
            return isBlockedIpv4(bytes[0] & 0xFF, bytes[1] & 0xFF);
        }
        if (address instanceof Inet6Address && bytes.length == 16) {
            // Unwrap IPv4-mapped IPv6 (::ffff:a.b.c.d) to prevent bypass via v6 notation.
            boolean ipv4Mapped = true;
            for (int i = 0; i < 10; i++) {
                if (bytes[i] != 0) {
                    ipv4Mapped = false;
                    break;
                }
            }
            if (ipv4Mapped && (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF) {
                int b0 = bytes[12] & 0xFF;
                int b1 = bytes[13] & 0xFF;
                int b2 = bytes[14] & 0xFF;
                return b0 == 0
                        || b0 == 127
                        || b0 == 10
                        || (b0 == 169 && b1 == 254)
                        || (b0 == 172 && b1 >= 16 && b1 <= 31)
                        || (b0 == 192 && b1 == 168)
                        || (b0 == 192 && b1 == 0 && b2 == 2)
                        || isBlockedIpv4(b0, b1);
            }
            // Block IPv6 Unique Local Address (fc00::/7).
            int firstByte = bytes[0] & 0xFF;
            return (firstByte & 0xFE) == 0xFC;
        }
        return false;
    }

    private static boolean isBlockedIpv4(int first, int second) {
        // Carrier-Grade NAT 100.64.0.0/10 and unspecified 0.0.0.0/8.
        if (first == 0) {
            return true;
        }
        return first == 100 && second >= 64 && second <= 127;
    }

    @FunctionalInterface
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}
