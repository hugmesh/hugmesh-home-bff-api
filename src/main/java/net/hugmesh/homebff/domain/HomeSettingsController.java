package net.hugmesh.homebff.domain;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import net.hugmesh.commons.web.ApiException;
import reactor.core.publisher.Mono;

/**
 * The admin console's "Home and buildings" page (hugmesh-generator#1643): which domain the
 * building app answers on. Reading it takes an ADMIN or SUPERADMIN (the {@code /bff/home/admin/**}
 * floor); changing it takes a SUPERADMIN, because the app belongs to one domain of the whole mesh.
 * Not checked against {@link HostDomain} itself, so the page works from any domain's console.
 */
@RestController
@RequestMapping("/bff/home/admin/settings")
public class HomeSettingsController {

    private final HostDomain hostDomain;
    private final String tenancyDomain;

    public HomeSettingsController(HostDomain hostDomain, @Value("${home.domain:default}") String tenancyDomain) {
        this.hostDomain = hostDomain;
        this.tenancyDomain = tenancyDomain;
    }

    /**
     * @param hostDomain    the domain the app answers on, or null for every domain
     * @param signInDomain  whose sign-ins the app serves: "default" is the mesh's own sign-in
     * @param canChange     whether the caller may change {@code hostDomain}
     */
    public record Settings(String hostDomain, String signInDomain, boolean canChange) { }

    public record HostDomainChange(String hostDomain) { }

    @GetMapping
    public Mono<Settings> read(Authentication auth) {
        return hostDomain.current().map(d -> view(d, auth));
    }

    @PutMapping("/host-domain")
    public Mono<Settings> change(@RequestBody(required = false) HostDomainChange change, Authentication auth) {
        if (!superadmin(auth)) {
            return Mono.error(ApiException.forbidden(
                    "Only a superadmin can choose the domain for home and building management."));
        }
        return hostDomain.change(change == null ? null : change.hostDomain(), auth.getName())
                .map(d -> view(d, auth));
    }

    private Settings view(Optional<String> domain, Authentication auth) {
        return new Settings(domain.orElse(null), tenancyDomain, superadmin(auth));
    }

    static boolean superadmin(Authentication auth) {
        return auth != null && auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).anyMatch("ROLE_SUPERADMIN"::equals);
    }
}
