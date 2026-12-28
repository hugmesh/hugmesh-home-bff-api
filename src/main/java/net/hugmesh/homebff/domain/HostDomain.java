package net.hugmesh.homebff.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import net.hugmesh.commons.web.ApiException;
import reactor.core.publisher.Mono;

/**
 * The one domain whose addresses the building app answers on (hugmesh-generator#1643): "turn
 * home and building management on for one domain". A mesh runs one Home Assistant, so the app
 * belongs to one domain. A request for {@code /bff/home/**} that arrived at another domain's
 * address is refused with a plain sentence, and so is one with no address at all.
 *
 * <p>WHAT THE ADDRESS IS. {@code X-Forwarded-Host} when present (the gateway rewrites
 * {@code Host} to the upstream service name), otherwise {@code Host}: the same reading as the
 * admin service's tab icons. The address the domain covers is the domain itself and every name
 * under it ({@code building.shop.example} is shop.example's). This picks WHERE the app is
 * offered; it is not what keeps people out of rooms. Roles and the per-room groups still decide
 * that on every request, so a forged header only reaches the same refusals elsewhere.
 *
 * <p>WHERE THE CHOICE COMES FROM. The {@code home_setting} row {@value #SETTING}. The build
 * names the domain ({@code --home-domain}, baked as {@code HOME_HOST_DOMAIN}); this service
 * writes that into the row once, at its first start, when no row exists. After that only a
 * SUPERADMIN changes it, in the admin console ({@code PUT /bff/home/admin/settings/host-domain}),
 * and a later start never overwrites that. A row with no value, or no row and no build value,
 * means every domain: what every mesh did before this option existed.
 *
 * <p>The row is read at most every {@link #TTL} per replica, so a change reaches every replica
 * within that time; the replica that wrote it uses it at once.
 */
@Component
public class HostDomain {

    private static final Logger log = LoggerFactory.getLogger(HostDomain.class);

    /** The setting's name in {@code home_setting}. */
    public static final String SETTING = "host-domain";
    /** How long one replica keeps the setting before reading it again. */
    static final Duration TTL = Duration.ofSeconds(30);
    /** The refusal for a request that arrived at another domain's address. */
    public static final String OFF_HERE = "Home and building management is not switched on for this domain.";
    /** The refusal when the setting cannot be read. */
    static final String UNREADABLE = "Home and building management cannot check this domain right now.";

    private static final Pattern NAME = Pattern.compile(
            "(?=.{1,253}$)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+");

    private final HomeSettingStore store;
    private final String fromBuild;
    private final Clock clock;
    private volatile Cached cached;

    private record Cached(Optional<String> domain, Instant readAt) { }

    @Autowired
    public HostDomain(HomeSettingStore store, @Value("${home.host-domain:}") String fromBuild) {
        this(store, fromBuild, Clock.systemUTC());
    }

    HostDomain(HomeSettingStore store, String fromBuild, Clock clock) {
        this.store = store;
        this.fromBuild = fromBuild;
        this.clock = clock;
    }

    /**
     * A domain name in its stored shape: trimmed, lowercase, without a final dot. Blank is
     * {@code null} (every domain). Anything that is not a DNS name with at least two labels is a
     * 400 with a sentence a person can act on.
     */
    public static String clean(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String d = raw.strip().toLowerCase(Locale.ROOT);
        if (d.endsWith(".")) {
            d = d.substring(0, d.length() - 1);
        }
        if (!NAME.matcher(d).matches()) {
            throw ApiException.badRequest("Give a domain name such as shop.example: lowercase letters, digits, "
                    + "hyphens and dots, with no address, port or path.");
        }
        return d;
    }

    /** Whether a request that arrived at {@code host} may use the app when it belongs to {@code domain}. */
    public static boolean covers(String domain, String host) {
        if (domain == null) {
            return true;
        }
        String h = host == null ? "" : host.strip().toLowerCase(Locale.ROOT);
        int comma = h.indexOf(',');
        if (comma >= 0) {
            h = h.substring(0, comma).strip();       // the first proxy's view is the client's
        }
        if (h.startsWith("[")) {
            return false;                            // an IPv6 literal belongs to no domain
        }
        int colon = h.indexOf(':');
        if (colon >= 0) {
            h = h.substring(0, colon);
        }
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        return h.equals(domain) || h.endsWith("." + domain);
    }

    /** The chosen domain, or empty for every domain. */
    public Mono<Optional<String>> current() {
        Cached c = cached;
        if (c != null && c.readAt().plus(TTL).isAfter(clock.instant())) {
            return Mono.just(c.domain());
        }
        return store.read(SETTING)
                .map(s -> Optional.ofNullable(s.value()))
                .switchIfEmpty(Mono.fromSupplier(() -> Optional.ofNullable(buildValue())))
                .doOnNext(d -> cached = new Cached(d, clock.instant()));
    }

    /** True when a request that arrived at {@code host} may use the app. Fails closed with a 503. */
    public Mono<Boolean> allows(String host) {
        return current()
                .map(d -> covers(d.orElse(null), host))
                .onErrorMap(e -> !(e instanceof ApiException), e -> {
                    log.warn("The home host-domain setting could not be read: {}", e.getClass().getSimpleName());
                    return ApiException.serviceUnavailable(UNREADABLE);
                });
    }

    /** A SUPERADMIN's choice. {@code null} or blank means every domain. */
    public Mono<Optional<String>> change(String raw, String updatedBy) {
        String domain;
        try {
            domain = clean(raw);
        } catch (ApiException e) {
            return Mono.error(e);
        }
        Optional<String> chosen = Optional.ofNullable(domain);
        return store.save(SETTING, domain, updatedBy)
                .then(Mono.fromSupplier(() -> {
                    cached = new Cached(chosen, clock.instant());
                    log.info("[home] the building app now answers on {} (set by {})",
                            domain == null ? "every domain" : domain, updatedBy);
                    return chosen;
                }));
    }

    /** At the first start, the build's choice becomes the stored setting. Never overwrites one. */
    @EventListener(ApplicationReadyEvent.class)
    public void seedFromBuild() {
        seed().subscribe(wrote -> { }, e -> log.warn("The build's home domain was not stored: {}",
                e.getClass().getSimpleName()));
    }

    Mono<Boolean> seed() {
        String domain = buildValue();
        if (domain == null) {
            return Mono.just(false);
        }
        return store.saveIfAbsent(SETTING, domain, "build").doOnNext(wrote -> {
            if (wrote) {
                cached = null;
                log.info("[home] the build chose {} for the building app", domain);
            }
        });
    }

    /** The build's value, or null when it named none or named something that is not a domain. */
    private String buildValue() {
        try {
            return clean(fromBuild);
        } catch (ApiException e) {
            log.warn("HOME_HOST_DOMAIN is not a domain name; the building app answers on every domain");
            return null;
        }
    }
}
