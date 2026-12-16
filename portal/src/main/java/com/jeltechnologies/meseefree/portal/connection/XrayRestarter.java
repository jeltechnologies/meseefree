package com.jeltechnologies.meseefree.portal.connection;

import com.jeltechnologies.meseefree.portal.config.PortalProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Asks the xray container to restart by changing a file it watches (see the xray service in
 * docker-compose.yaml), which avoids giving the portal control over Docker. Installations with an
 * older docker-compose.yaml don't watch it; there the operator has to restart xray by hand.
 */
@Component
public class XrayRestarter {

    private static final Path MARKER = Path.of("/etc/xray/tls/xray-restart");

    private final boolean automatic;

    public XrayRestarter(PortalProperties properties) {
        this.automatic = properties.xrayAutoRestart();
    }

    public boolean automatic() {
        return automatic;
    }

    public void requestRestart() {
        if (!automatic) {
            return;
        }
        try {
            Files.writeString(MARKER, UUID.randomUUID() + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write " + MARKER, e);
        }
    }
}
