package net.hugmesh.homebff.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;

import net.hugmesh.commons.web.ApiException;
import net.hugmesh.homebff.domain.HomeSettingsController.HostDomainChange;
import net.hugmesh.homebff.domain.HomeSettingsController.Settings;
import net.hugmesh.homebff.support.MemorySettingStore;

class HomeSettingsControllerTest {

    private final MemorySettingStore store = new MemorySettingStore();
    private final HostDomain hostDomain = new HostDomain(store, "shop.example");
    private final HomeSettingsController controller = new HomeSettingsController(hostDomain, "default");

    private static TestingAuthenticationToken as(String role) {
        return new TestingAuthenticationToken("someone", "n/a", role);
    }

    @Test
    void anAdminReadsTheDomainButMayNotChangeIt() {
        Settings s = controller.read(as("ROLE_ADMIN")).block();
        assertEquals(new Settings("shop.example", "default", false), s);
        var e = assertThrows(ApiException.class,
                () -> controller.change(new HostDomainChange("blog.example"), as("ROLE_ADMIN")).block());
        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("shop.example", controller.read(as("ROLE_ADMIN")).block().hostDomain());
    }

    @Test
    void aSuperadminChangesItAndCanSwitchItBackToEveryDomain() {
        Settings s = controller.change(new HostDomainChange("Blog.Example"), as("ROLE_SUPERADMIN")).block();
        assertEquals(new Settings("blog.example", "default", true), s);
        assertTrue(hostDomain.allows("blog.example").block());
        Settings every = controller.change(new HostDomainChange(" "), as("ROLE_SUPERADMIN")).block();
        assertNull(every.hostDomain());
        assertTrue(hostDomain.allows("shop.example").block());
        assertNull(controller.change(null, as("ROLE_SUPERADMIN")).block().hostDomain());
    }

    @Test
    void aBadNameIsA400() {
        var e = assertThrows(ApiException.class, () -> controller.change(
                new HostDomainChange("shop.example/building"), as("ROLE_SUPERADMIN")).block());
        assertEquals(HttpStatus.BAD_REQUEST, e.status());
    }

    @Test
    void onlyTheSuperadminRoleCounts() {
        assertFalse(HomeSettingsController.superadmin(as("ROLE_HOME_MANAGER")));
        assertFalse(HomeSettingsController.superadmin(null));
        assertTrue(HomeSettingsController.superadmin(as("ROLE_SUPERADMIN")));
    }
}
