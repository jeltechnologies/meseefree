package com.jeltechnologies.meseefree.portal.camouflage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Reads the domains found by the scanner container (scanner/find-sni.sh), best first. */
@Component
public class CamouflageCandidates {

    private static final Logger log = LoggerFactory.getLogger(CamouflageCandidates.class);
    private static final Path FILE = Path.of("/etc/xray/sni-candidates.tsv");

    public record Candidate(String domain, String reasons) {
    }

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
