package com.jeltechnologies.meseefree.portal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;
import java.util.Optional;

@ConfigurationProperties
public record PortalProperties(String xrayPort, String portalPort, String portalUserName, String portalPassword, String domain,
                               boolean xrayAutoRestart, String ownWebsite, boolean scanOnRequest) {

    /**
     * Whether the bootstrap credentials from .env are set. They're only honored until the operator
     * changes them on first login; after that the stored (hashed) credentials replace them.
     */
    public boolean bootstrapCredentialsConfigured() {
        return portalUserName != null && !portalUserName.isEmpty()
                && portalPassword != null && !portalPassword.isEmpty();
    }

    public boolean domainConfigured() {
        return domain != null && !domain.isEmpty();
    }

    /**
     * The domain our own website container serves, if any. {@code ownWebsite} is that container's
     * address; it's absent with a docker-compose.yaml from before that container existed.
     */
    public Optional<String> ownWebsiteDomain() {
        boolean available = domainConfigured() && ownWebsite != null && !ownWebsite.isEmpty();
        return available ? Optional.of(domain.strip().toLowerCase(Locale.ROOT)) : Optional.empty();
    }
}
