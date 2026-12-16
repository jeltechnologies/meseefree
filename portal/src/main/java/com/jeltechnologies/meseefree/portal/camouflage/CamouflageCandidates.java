package com.jeltechnologies.meseefree.portal.camouflage;

import com.jeltechnologies.meseefree.portal.config.PortalProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** The domains found by the scanner containers (scanner/find-sni.sh), and asking for a new scan. */
@Component
public class CamouflageCandidates {

    private static final Logger log = LoggerFactory.getLogger(CamouflageCandidates.class);
    private static final Path FILE = Path.of("/etc/xray/sni-candidates.tsv");

    /** The scanner copies the id in REQUEST to DONE when it has finished. */
    private static final Path REQUEST = Path.of("/etc/xray/tls/scan-request");
    private static final Path DONE = Path.of("/etc/xray/sni-scan-done");

    private final PortalProperties properties;

    public CamouflageCandidates(PortalProperties properties) {
        this.properties = properties;
    }

    public record Candidate(String domain, String reasons) {
    }

    /** False with a docker-compose.yaml that has no scanner-on-request service. */
    public boolean canScan() {
        return properties.scanOnRequest();
    }

    public boolean scanned() {
        return Files.exists(FILE);
    }

    public synchronized void requestScan() {
        if (!canScan() || scanning()) {
            return;
        }
        try {
            Files.writeString(REQUEST, UUID.randomUUID() + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write " + REQUEST, e);
        }
    }

    public boolean scanning() {
        String request = read(REQUEST);
        return canScan() && !request.isEmpty() && !request.equals(read(DONE));
    }

    private static String read(Path file) {
        try {
            return Files.exists(file) ? Files.readString(file).strip() : "";
        } catch (IOException e) {
            log.warn("Could not read {}: {}", file, e.toString());
            return "";
        }
    }

    /** Best first. */
    public List<Candidate> list() {
        if (!Files.exists(FILE)) {
            return List.of();
        }
        try {
            return Files.readAllLines(FILE).stream()
                    .map(line -> line.split("\t"))
                    .filter(fields -> fields.length == 4)
                    .map(fields -> new Candidate(fields[0], fields[3]))
                    .toList();
        } catch (IOException e) {
            log.warn("Could not read {}: {}", FILE, e.toString());
            return List.of();
        }
    }
}
