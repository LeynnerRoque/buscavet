package br.com.buscavet.infrastructure.security;

import io.vertx.core.http.HttpConnection;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.net.SocketAddress;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Resolves the real client IP address safely without trusting spoofed X-Forwarded-For headers.
 *
 * Security model:
 * - Reads the real TCP peer address from the underlying connection (before Vert.x proxy rewriting).
 * - Only consults X-Forwarded-For when the immediate TCP peer belongs to the explicit trusted-proxies list.
 * - Walks X-Forwarded-For from right to left, skipping trusted proxy hops, and returns the first
 *   untrusted valid IP literal — preventing attackers from bypassing rate limits by prepending fake IPs.
 */
@ApplicationScoped
@Slf4j
public class ClientIpResolver {
    private static final String DEFAULT_TRUSTED_PROXIES = "127.0.0.1,::1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16";

    private final List<CidrRule> trustedProxies;

    @Inject
    public ClientIpResolver(
            @ConfigProperty(name = "buscavet.auth.trusted-proxies", defaultValue = DEFAULT_TRUSTED_PROXIES) String trustedProxiesConfig) {
        this.trustedProxies = parseTrustedProxies(trustedProxiesConfig);
    }

    public String resolve(RoutingContext routingContext, String xForwardedForHeader) {
        String socketPeerIp = extractSocketPeerIp(routingContext);
        return resolve(socketPeerIp, xForwardedForHeader);
    }

    /**
     * Pure deterministic IP resolution suitable for both runtime and isolated unit testing.
     */
    public String resolve(String socketPeerIp, String xForwardedForHeader) {
        String normalizedPeer = normalizeIpLiteral(socketPeerIp);
        if (normalizedPeer == null) {
            return "unknown";
        }
        if (!isTrustedProxy(normalizedPeer)) {
            return normalizedPeer;
        }
        if (xForwardedForHeader == null || xForwardedForHeader.isBlank()) {
            return normalizedPeer;
        }
        String[] hops = xForwardedForHeader.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String candidate = normalizeIpLiteral(hops[i]);
            if (candidate == null) {
                // Malformed/poisoned rightmost hop: fail safe to the verified socket peer IP.
                return normalizedPeer;
            }
            if (!isTrustedProxy(candidate)) {
                return candidate;
            }
        }
        return normalizedPeer;
    }

    public boolean isTrustedProxy(String ipLiteral) {
        byte[] bytes = parseIpBytes(ipLiteral);
        if (bytes == null) {
            return false;
        }
        for (CidrRule rule : trustedProxies) {
            if (rule.matches(bytes)) {
                return true;
            }
        }
        return false;
    }

    private static String extractSocketPeerIp(RoutingContext routingContext) {
        if (routingContext == null || routingContext.request() == null) {
            return null;
        }
        HttpServerRequest request = routingContext.request();
        HttpConnection connection = request.connection();
        if (connection != null) {
            SocketAddress peer = connection.remoteAddress();
            if (peer != null && peer.host() != null && !peer.host().isBlank()) {
                return peer.host();
            }
        }
        SocketAddress fallback = request.remoteAddress();
        return fallback != null ? fallback.host() : null;
    }

    private static List<CidrRule> parseTrustedProxies(String config) {
        List<CidrRule> rules = new ArrayList<>();
        if (config == null || config.isBlank()) {
            return rules;
        }
        for (String rawEntry : config.split(",")) {
            String entry = rawEntry.trim();
            if (entry.isEmpty()) {
                continue;
            }
            try {
                int slash = entry.indexOf('/');
                String ipPart = slash >= 0 ? entry.substring(0, slash).trim() : entry;
                byte[] networkBytes = parseIpBytes(ipPart);
                if (networkBytes == null) {
                    log.warn("Ignoring invalid trusted proxy entry in buscavet.auth.trusted-proxies: {}", entry);
                    continue;
                }
                int maxBits = networkBytes.length * 8;
                int prefixLength = maxBits;
                if (slash >= 0) {
                    prefixLength = Integer.parseInt(entry.substring(slash + 1).trim());
                    if (prefixLength < 0 || prefixLength > maxBits) {
                        log.warn("Ignoring out-of-range CIDR prefix in buscavet.auth.trusted-proxies: {}", entry);
                        continue;
                    }
                }
                rules.add(new CidrRule(networkBytes, prefixLength));
            } catch (Exception ex) {
                log.warn("Ignoring malformed trusted proxy entry in buscavet.auth.trusted-proxies: {}", entry);
            }
        }
        return List.copyOf(rules);
    }

    /**
     * Strictly validates and normalizes a numeric IPv4 or IPv6 literal without ever performing DNS resolution.
     */
    static String normalizeIpLiteral(String raw) {
        if (raw == null) {
            return null;
        }
        String candidate = raw.trim();
        if (candidate.isEmpty() || candidate.length() > 64) {
            return null;
        }
        // Strip surrounding quotes if any proxy wrapped the value
        if (candidate.startsWith("\"") && candidate.endsWith("\"") && candidate.length() > 2) {
            candidate = candidate.substring(1, candidate.length() - 1).trim();
        }
        // Handle bracketed IPv6 with optional port, e.g. [::1]:8443
        if (candidate.startsWith("[")) {
            int close = candidate.indexOf(']');
            if (close <= 1) {
                return null;
            }
            candidate = candidate.substring(1, close);
        } else if (candidate.indexOf(':') != -1 && candidate.indexOf(':') == candidate.lastIndexOf(':')) {
            // IPv4 with port, e.g. 203.0.113.5:54321
            candidate = candidate.substring(0, candidate.indexOf(':'));
        }
        // Strip IPv6 zone index if present (e.g. fe80::1%eth0)
        int percent = candidate.indexOf('%');
        if (percent > 0) {
            candidate = candidate.substring(0, percent);
        }

        byte[] bytes = parseIpBytes(candidate);
        if (bytes == null) {
            return null;
        }
        try {
            InetAddress normalized = InetAddress.getByAddress(bytes);
            return normalized.getHostAddress().toLowerCase(Locale.ROOT);
        } catch (Exception ex) {
            return null;
        }
    }

    private static byte[] parseIpBytes(String literal) {
        if (literal == null || literal.isBlank()) {
            return null;
        }
        String trimmed = literal.trim();
        if (!isValidNumericIpSyntax(trimmed)) {
            return null;
        }
        try {
            InetAddress addr = InetAddress.getByName(trimmed);
            byte[] rawBytes = addr.getAddress();
            // Unwrap IPv4-mapped IPv6 (::ffff:a.b.c.d) to canonical 4-byte IPv4
            if (addr instanceof Inet6Address && rawBytes.length == 16 && isIpv4Mapped(rawBytes)) {
                byte[] ipv4 = new byte[4];
                System.arraycopy(rawBytes, 12, ipv4, 0, 4);
                return ipv4;
            }
            if (addr instanceof Inet4Address || addr instanceof Inet6Address) {
                return rawBytes;
            }
            return null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean isValidNumericIpSyntax(String s) {
        boolean hasDot = s.indexOf('.') >= 0;
        boolean hasColon = s.indexOf(':') >= 0;
        if (!hasDot && !hasColon) {
            return false;
        }
        if (hasDot && !hasColon) {
            // Strict IPv4: 4 decimal octets 0..255
            String[] parts = s.split("\\.", -1);
            if (parts.length != 4) {
                return false;
            }
            for (String part : parts) {
                if (part.isEmpty() || part.length() > 3) {
                    return false;
                }
                for (int i = 0; i < part.length(); i++) {
                    char c = part.charAt(i);
                    if (c < '0' || c > '9') {
                        return false;
                    }
                }
                int val = Integer.parseInt(part);
                if (val < 0 || val > 255) {
                    return false;
                }
            }
            return true;
        }
        // IPv6 (optionally containing embedded IPv4): allow only hex digits, ':', and '.'
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex && c != ':' && c != '.') {
                return false;
            }
        }
        return true;
    }

    private static boolean isIpv4Mapped(byte[] addr) {
        for (int i = 0; i < 10; i++) {
            if (addr[i] != 0) {
                return false;
            }
        }
        return (addr[10] & 0xFF) == 0xFF && (addr[11] & 0xFF) == 0xFF;
    }

    private record CidrRule(byte[] network, int prefixLength) {
        boolean matches(byte[] address) {
            if (address == null || address.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            int remainingBits = prefixLength % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (address[fullBytes] & mask) == (network[fullBytes] & mask);
            }
            return true;
        }
    }
}
