package net.hugmesh.homebff.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Minimal OpenAPI document metadata for the home BFF spec served by
 * springdoc-openapi-starter-webflux-ui at {@code /v3/api-docs}.
 *
 * <p>Sets a stable {@code info.title} (the service name) + {@code info.version} so
 * the generated artefacts downstream are sensibly named: the platform
 * ng-openapi-gen typed client for the paired hugmesh-home-ui (PR5) and the docs
 * pipeline key off these fields. A programmatic {@link OpenAPI} bean is used
 * (rather than the {@code @OpenAPIDefinition} annotation) so the metadata is plain
 * bean wiring — no annotation reflection scan, which keeps the GraalVM native
 * build hint surface minimal.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    @Bean
    OpenAPI homeBffOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("hugmesh-home-bff-api")
                        .version("0.2.0")
                        .description("Home BFF API (/bff/home/**): home and building management in front of "
                                + "Home Assistant. Buildings (name, address) are kept here; rooms are Home "
                                + "Assistant areas. Which rooms a person may use is read from their "
                                + "Casdoor groups (home--<building>--<room>, or home--<building> for a "
                                + "whole building) on every request. Admin surfaces are domain-scoped."));
    }
}
