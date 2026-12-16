package com.jeltechnologies.meseefree.portal.connection;

import com.jeltechnologies.meseefree.portal.config.PortalProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The parts of xray's config.json the portal may change. xray reads that file only at its own
 * startup, so changes take effect after an xray restart (see {@link XrayRestarter}).
 *
 * <ul>
 * <li>The connection label, kept in the client's "email" field. REALITY doesn't use it, xray only
 * shows it in its access log.</li>
 * <li>The camouflage domains. The first one is the active domain, used in the VLESS link; any
 * others are earlier domains that existing clients still use.</li>
 * </ul>
 */
@Component
public class XrayConfigStore {

    private static final Path CONFIG_FILE = Path.of("/etc/xray/config.json");

    /** Tags everything {@link #writeDomains} adds, so it can be found and rebuilt. */
    private static final String DEST_TAG = "reality-dest";
    private static final int DEST_PORT = 10443;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final PortalProperties properties;

    public XrayConfigStore(PortalProperties properties) {
        this.properties = properties;
    }

    public synchronized Optional<String> readLabel() {
        String email = clientNode(readRoot()).path("email").asString("");
        return email.isBlank() ? Optional.empty() : Optional.of(email);
    }

    public synchronized void writeLabel(String label) {
        ObjectNode root = readRoot();
        clientNode(root).put("email", label);
        writeRoot(root);
    }

    public synchronized List<String> readDomains() {
        List<String> domains = new ArrayList<>();
        for (JsonNode name : realitySettings(readRoot()).path("serverNames")) {
            domains.add(name.asString());
        }
        return domains;
    }

    /**
     * REALITY accepts several domains but forwards unrecognized visitors to only one website. With
     * one domain that is the website itself. With more, it's an internal listener that passes each
     * visitor on to the website they asked for, so every domain still shows its own genuine
     * certificate. Visitors asking for anything else end up at the active domain, as usual.
     *
     * <p>The operator's own domain leads back to xray, which would loop forever, so it goes straight
     * to the website container instead.
     */
    public synchronized void writeDomains(List<String> domains) {
        ObjectNode root = readRoot();
        ObjectNode reality = realitySettings(root);
        String active = domains.getFirst();
        Set<String> own = ownDomains(root);

        ArrayNode serverNames = reality.putArray("serverNames");
        domains.forEach(serverNames::add);
        reality.remove("target"); // newer alias of "dest"

        ArrayNode inbounds = (ArrayNode) root.get("inbounds");
        ArrayNode outbounds = root.withArray("outbounds");
        ArrayNode rules = root.withObject("routing").withArray("rules");
        removeIf(inbounds, "tag");
        removeIf(outbounds, "tag");
        removeIf(rules, "outboundTag");

        if (domains.size() == 1) {
            reality.put("dest", websiteAddress(active, own));
        } else {
            reality.put("dest", "127.0.0.1:" + DEST_PORT);

            ObjectNode inbound = inbounds.addObject();
            inbound.put("tag", DEST_TAG).put("listen", "127.0.0.1").put("port", DEST_PORT).put("protocol", "dokodemo-door");
            inbound.putObject("settings").put("address", active).put("port", 443).put("network", "tcp");
            ObjectNode sniffing = inbound.putObject("sniffing");
            sniffing.put("enabled", true).put("routeOnly", true).putArray("destOverride").add("tls");

            // Ahead of all other rules, which are meant for the clients' own traffic.
            int position = 0;
            for (String domain : domains) {
                String tag = DEST_TAG + "-" + domain;
                ObjectNode outbound = outbounds.addObject().put("protocol", "freedom").put("tag", tag);
                outbound.putObject("settings").put("redirect", websiteAddress(domain, own));
                if (!domain.equals(active)) {
                    ObjectNode rule = rules.insertObject(position++);
                    rule.put("type", "field").put("outboundTag", tag);
                    rule.putArray("inboundTag").add(DEST_TAG);
                    rule.putArray("domain").add("full:" + domain);
                }
            }
            ObjectNode rule = rules.insertObject(position);
            rule.put("type", "field").put("outboundTag", DEST_TAG + "-" + active);
            rule.putArray("inboundTag").add(DEST_TAG);
        }
        writeRoot(root);
    }

    private String websiteAddress(String domain, Set<String> own) {
        return own.contains(domain) ? properties.ownWebsite() : domain + ":443";
    }

    /**
     * DOMAIN, plus domains already sent to our own website: after changing DOMAIN in .env, the
     * previous one may still be accepted and still points at this server.
     */
    private Set<String> ownDomains(ObjectNode root) {
        Set<String> own = new HashSet<>();
        properties.ownWebsiteDomain().ifPresent(own::add);
        String address = properties.ownWebsite();
        if (address == null || address.isEmpty()) {
            return own;
        }
        ObjectNode reality = realitySettings(root);
        if (address.equals(reality.path("dest").asString(""))) {
            reality.path("serverNames").forEach(name -> own.add(name.asString()));
        }
        for (JsonNode outbound : root.path("outbounds")) {
            String tag = outbound.path("tag").asString("");
            if (tag.startsWith(DEST_TAG + "-") && address.equals(outbound.path("settings").path("redirect").asString(""))) {
                own.add(tag.substring(DEST_TAG.length() + 1));
            }
        }
        return own;
    }

    private static void removeIf(ArrayNode nodes, String field) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            if (nodes.get(i).path(field).asString("").startsWith(DEST_TAG)) {
                nodes.remove(i);
            }
        }
    }

    private ObjectNode readRoot() {
        try {
            return (ObjectNode) objectMapper.readTree(Files.readAllBytes(CONFIG_FILE));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read " + CONFIG_FILE, e);
        }
    }

    private void writeRoot(ObjectNode root) {
        byte[] json = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
        // Write into the existing inode (not a temp-file-then-rename) so the host-mounted file
        // keeps its owner/permissions — same invariant generate-identity.sh follows for this file.
        try (var out = Files.newOutputStream(CONFIG_FILE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            out.write(json);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write " + CONFIG_FILE, e);
        }
    }

    private static ObjectNode clientNode(JsonNode root) {
        return object(root.path("inbounds").path(0).path("settings").path("clients").path(0),
                "inbounds[0].settings.clients[0]");
    }

    private static ObjectNode realitySettings(JsonNode root) {
        return object(root.path("inbounds").path(0).path("streamSettings").path("realitySettings"),
                "inbounds[0].streamSettings.realitySettings");
    }

    private static ObjectNode object(JsonNode node, String path) {
        if (!(node instanceof ObjectNode objectNode)) {
            throw new IllegalStateException("Missing " + path + " in " + CONFIG_FILE);
        }
        return objectNode;
    }
}
