package net.hugmesh.homebff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Home BFF: the backend for the home and building management option (design:
 * docs/HOME-BUILDING.md in hugmesh-generator).
 *
 * <p>It is the ONLY thing that talks to Home Assistant. The browser and the wall-terminal
 * kiosk reach it through the gateway, signed in as a Casdoor user:
 *
 * <pre>browser or kiosk -> gateway /bff/home/** -> THIS BFF -> Home Assistant</pre>
 *
 * <p>It owns three things Home Assistant does not give us: the buildings a domain manages
 * (name and postal address, kept in its own table), the check of WHICH ROOMS a person may
 * use (read from their Casdoor groups on every request), and, later, kiosk registration
 * and voice profiles.
 */
@SuppressWarnings("checkstyle:HideUtilityClassConstructor")
@SpringBootApplication
public class HomeBffApplication {

    public static void main(String[] args) {
        SpringApplication.run(HomeBffApplication.class, args);
    }
}
