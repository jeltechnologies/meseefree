package com.jeltechnologies.meseefree.portal.camouflage;

import com.jeltechnologies.meseefree.portal.config.PortalProperties;
import com.jeltechnologies.meseefree.portal.connection.ConnectionInfoProvider;
import com.jeltechnologies.meseefree.portal.connection.DomainDnsCheckService;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Checks that REALITY can use a website as its disguise, because a wrong one locks every client
 * out: it must be reachable and support TLS 1.3, X25519 and HTTP/2 with a valid certificate.
 */
@Component
public class CamouflageDomainChecker {

    private static final int TIMEOUT_MS = 6000;
    private static final Pattern HOSTNAME =
            Pattern.compile("(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]*[a-z0-9]");
    /** The same names xray warns about at startup. */
    private static final Pattern FLAGGED = Pattern.compile(".*(apple|icloud|microsoft).*|.*\\.(ru|ir|cn)");

    private final PortalProperties properties;
    private final ConnectionInfoProvider connectionInfoProvider;
    private final DomainDnsCheckService domainDnsCheckService;

    public CamouflageDomainChecker(PortalProperties properties, ConnectionInfoProvider connectionInfoProvider,
                                   DomainDnsCheckService domainDnsCheckService) {
        this.properties = properties;
        this.connectionInfoProvider = connectionInfoProvider;
        this.domainDnsCheckService = domainDnsCheckService;
    }

    /** Accepts a pasted URL too: "https://Example.com/page" becomes "example.com". */
    public static String normalize(String input) {
        return input.strip().toLowerCase(Locale.ROOT)
                .replaceFirst("^https?://", "")
                .replaceFirst("/.*$", "");
    }

    public static boolean flagged(String domain) {
        return FLAGGED.matcher(domain).matches();
    }

    /** @throws IllegalArgumentException with a message for the operator if the domain is unusable */
    public void check(String domain) {
        if (!HOSTNAME.matcher(domain).matches()) {
            throw new IllegalArgumentException("That is not a valid domain name.");
        }
        if (properties.ownWebsiteDomain().filter(domain::equals).isPresent()) {
            // A missing certificate is only temporary and REALITY works without, so that's no obstacle.
            ownWebsiteAddress(domain);
            return;
        }
        List<InetAddress> addresses = resolve(domain);
        if (addresses.stream().anyMatch(a -> a.getHostAddress().equals(connectionInfoProvider.publicIp()))) {
            throw new IllegalArgumentException(domain + " points to this server, but only the DOMAIN set in .env has a website here.");
        }
        if (!addresses.stream().allMatch(CamouflageDomainChecker::isPublic)) {
            throw new IllegalArgumentException(domain + " is not a public website.");
        }
        handshake(domain, addresses.getFirst());
    }

    /** Where our own website runs. Also checks that the domain points to this server. */
    private InetAddress ownWebsiteAddress(String domain) {
        if (!domainDnsCheckService.resolvesToThisServer(domain)) {
            throw new IllegalArgumentException(domain + " does not point to this server. Set its DNS A record to "
                    + connectionInfoProvider.publicIp() + ".");
        }
        try {
            return InetAddress.getByName(properties.ownWebsite().replaceFirst(":.*", ""));
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("The website container is not running. Run: docker compose up -d");
        }
    }

    /** What is currently wrong with the operator's own website, for display. Empty when it's fine. */
    public Optional<String> ownWebsiteProblem() {
        return properties.ownWebsiteDomain().flatMap(domain -> {
            InetAddress website;
            try {
                website = ownWebsiteAddress(domain);
            } catch (IllegalArgumentException e) {
                return Optional.of(e.getMessage());
            }
            try {
                handshake(domain, website);
                return Optional.empty();
            } catch (IllegalArgumentException e) {
                return Optional.of("You can use this domain, but it has no trusted certificate yet. That can take a few "
                        + "minutes after the first start, and needs port 80 of this server to be reachable.");
            }
        });
    }

    private static List<InetAddress> resolve(String domain) {
        try {
            List<InetAddress> addresses = Arrays.stream(InetAddress.getAllByName(domain))
                    .filter(Inet4Address.class::isInstance).toList();
            if (!addresses.isEmpty()) {
                return addresses;
            }
        } catch (UnknownHostException e) {
            // Same message as for a domain without IPv4 addresses.
        }
        throw new IllegalArgumentException("Could not find a website at " + domain + ". Check the spelling.");
    }

    private static boolean isPublic(InetAddress address) {
        byte[] b = address.getAddress();
        boolean carrierNat = (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
        return !(address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress() || carrierNat);
    }

    private static void handshake(String domain, InetAddress address) {
        try (Socket tcp = new Socket()) {
            tcp.connect(new InetSocketAddress(address, 443), TIMEOUT_MS);
            tcp.setSoTimeout(TIMEOUT_MS);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (SSLSocket tls = (SSLSocket) factory.createSocket(tcp, domain, 443, true)) {
                SSLParameters parameters = tls.getSSLParameters();
                parameters.setProtocols(new String[]{"TLSv1.3"});
                parameters.setNamedGroups(new String[]{"x25519"});
                parameters.setApplicationProtocols(new String[]{"h2", "http/1.1"});
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(parameters);
                tls.startHandshake();
                if (!"h2".equals(tls.getApplicationProtocol())) {
                    throw new IllegalArgumentException(domain + " can't be used: it doesn't support HTTP/2.");
                }
            }
        } catch (SSLException e) {
            throw new IllegalArgumentException(domain
                    + " can't be used: it has no valid certificate or doesn't support TLS 1.3.");
        } catch (IOException e) {
            throw new IllegalArgumentException(domain + " can't be used: it doesn't respond.");
        }
    }
}
