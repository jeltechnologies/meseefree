package com.jeltechnologies.meseefree.portal.web;

import com.jeltechnologies.meseefree.portal.camouflage.CamouflageCandidates;
import com.jeltechnologies.meseefree.portal.camouflage.CamouflageDomainChecker;
import com.jeltechnologies.meseefree.portal.config.PortalProperties;
import com.jeltechnologies.meseefree.portal.connection.ConnectionInfoProvider;
import com.jeltechnologies.meseefree.portal.connection.XrayRestarter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.UncheckedIOException;
import java.util.List;

/** Change the website the connection is disguised as, and manage the earlier ones still accepted. */
@Controller
public class CamouflageController {

    private static final Logger log = LoggerFactory.getLogger(CamouflageController.class);

    private final ConnectionInfoProvider connectionInfoProvider;
    private final CamouflageDomainChecker checker;
    private final CamouflageCandidates candidates;
    private final XrayRestarter xrayRestarter;
    private final PortalProperties properties;

    public CamouflageController(ConnectionInfoProvider connectionInfoProvider, CamouflageDomainChecker checker,
                                CamouflageCandidates candidates, XrayRestarter xrayRestarter,
                                PortalProperties properties) {
        this.connectionInfoProvider = connectionInfoProvider;
        this.checker = checker;
        this.candidates = candidates;
        this.xrayRestarter = xrayRestarter;
        this.properties = properties;
    }

    @GetMapping("/camouflage")
    public String form(Model model) {
        List<String> domains = connectionInfoProvider.camouflageDomains();
        model.addAttribute("active", domains.getFirst());
        model.addAttribute("activeFlagged", CamouflageDomainChecker.flagged(domains.getFirst()));
        model.addAttribute("earlier", domains.subList(1, domains.size()));
        String ownDomain = properties.ownWebsiteDomain().orElse(null);
        model.addAttribute("ownDomain", ownDomain);
        // DOMAIN is set, but docker-compose.yaml predates the website container.
        model.addAttribute("websiteMissing", ownDomain == null && properties.domainConfigured());
        model.addAttribute("ownProblem", checker.ownWebsiteProblem().orElse(null));
        model.addAttribute("inUnitedStates", "United States".equals(connectionInfoProvider.connectionInfo().country()));
        List<CamouflageCandidates.Candidate> found = candidates.list();
        model.addAttribute("candidates", found);
        model.addAttribute("scanned", candidates.scanned());
        model.addAttribute("scanning", candidates.scanning());
        model.addAttribute("canScan", candidates.canScan());
        if (!model.containsAttribute("selected") && !model.containsAttribute("entered")) {
            // Start with the current website selected, under whichever method it belongs to.
            String active = domains.getFirst();
            boolean listed = active.equals(ownDomain) || found.stream().anyMatch(c -> c.domain().equals(active));
            model.addAttribute(listed ? "selected" : "entered", active);
        }
        model.addAttribute("applied", model.containsAttribute("changed") || model.containsAttribute("removed"));
        model.addAttribute("autoRestart", xrayRestarter.automatic());
        return "camouflage";
    }

    @PostMapping("/camouflage")
    public String change(@RequestParam(defaultValue = "") String choice, @RequestParam(defaultValue = "") String domain,
                         Model model, RedirectAttributes redirect) {
        // "choice" is the own domain or one of the suggestions, or blank when the operator enters their own domain.
        boolean suggested = !choice.isBlank();
        String normalized = CamouflageDomainChecker.normalize(suggested ? choice : domain);
        if (suggested) {
            model.addAttribute("selected", normalized);
        }
        if (normalized.equals(connectionInfoProvider.camouflageDomains().getFirst())) {
            return "redirect:/camouflage"; // already in use
        }
        try {
            checker.check(normalized);
            connectionInfoProvider.changeCamouflageDomain(normalized);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage(), normalized, model);
        } catch (UncheckedIOException e) {
            return saveError(e, normalized, model);
        }
        redirect.addFlashAttribute("changed", true);
        return "redirect:/camouflage";
    }

    @PostMapping("/camouflage/remove")
    public String remove(@RequestParam String domain, Model model, RedirectAttributes redirect) {
        try {
            connectionInfoProvider.removeCamouflageDomain(domain);
        } catch (UncheckedIOException e) {
            return saveError(e, "", model);
        }
        redirect.addFlashAttribute("removed", domain);
        return "redirect:/camouflage";
    }

    @PostMapping("/camouflage/scan")
    public String scan(Model model) {
        try {
            candidates.requestScan();
        } catch (UncheckedIOException e) {
            return saveError(e, "", model);
        }
        return "redirect:/camouflage";
    }

    private String saveError(UncheckedIOException e, String domain, Model model) {
        log.error("Could not save the camouflage domain", e);
        return error("Could not save the change: " + e.getCause().getMessage()
                + ". Check the volumes in docker-compose.yaml.", domain, model);
    }

    private String error(String message, String domain, Model model) {
        model.addAttribute("error", message);
        if (!model.containsAttribute("selected")) {
            model.addAttribute("entered", domain);
        }
        return form(model);
    }
}
