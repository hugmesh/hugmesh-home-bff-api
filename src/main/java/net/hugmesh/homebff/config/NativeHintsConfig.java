package net.hugmesh.homebff.config;

import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportRuntimeHints;
import net.hugmesh.homebff.access.HomeMeController;
import net.hugmesh.homebff.assistant.Room;
import net.hugmesh.homebff.building.BuildingRecord;
import net.hugmesh.homebff.building.HomeBuildingsController;
import net.hugmesh.homebff.domain.HomeSettingsController;
import net.hugmesh.homebff.manage.HomeManageController;
import net.hugmesh.homebff.manage.Person;

/**
 * GraalVM native-image / AOT reachability hints for the bits the static analyzer
 * cannot see through on its own — the same shape as the other BFFs'
 * {@code NativeHintsConfig}.
 *
 * <p>Spring Boot's own AOT processing covers the framework surface (the WebFlux
 * codecs, the reactive OAuth2 resource-server JWT pipeline, R2DBC, and the Jackson
 * auto-configuration). What it cannot always infer:
 *
 * <ul>
 *   <li><b>JSON-bound DTOs / entities</b> reached reflectively through Jackson — the
 *       records crossing the HTTP boundary ({@link HomeMeController.MeDto}). They need
 *       explicit binding hints
 *       so their canonical constructors/accessors survive native image.</li>
 *   <li><b>The springdoc Swagger UI webjar resources</b> — native-image strips
 *       classpath resources by default; the bundled assets 404 without an explicit
 *       resource-include pattern. The raw {@code /v3/api-docs} JSON (what
 *       ng-openapi-gen + the docs pipeline consume) is bean-produced and unaffected.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ImportRuntimeHints(NativeHintsConfig.Hints.class)
public class NativeHintsConfig {

    static class Hints implements RuntimeHintsRegistrar {
        @Override
        public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
            hints.reflection()
                    .registerType(HomeMeController.MeDto.class, dtoCategories())
                    .registerType(Room.class, dtoCategories())
                    .registerType(Person.class, dtoCategories())
                    .registerType(Person[].class, dtoCategories())
                    .registerType(HomeManageController.Building.class, dtoCategories())
                    .registerType(HomeManageController.Managed.class, dtoCategories())
                    .registerType(BuildingRecord.class, dtoCategories())
                    .registerType(HomeBuildingsController.FloorView.class, dtoCategories())
                    .registerType(HomeBuildingsController.BuildingView.class, dtoCategories())
                    .registerType(HomeBuildingsController.Places.class, dtoCategories())
                    .registerType(HomeBuildingsController.BuildingChange.class, dtoCategories())
                    .registerType(HomeSettingsController.Settings.class, dtoCategories())
                    .registerType(HomeSettingsController.HostDomainChange.class, dtoCategories());

            hints.resources()
                    .registerPattern("META-INF/resources/webjars/swagger-ui/*")
                    .registerPattern("META-INF/resources/webjars/swagger-ui/**");
        }

        private static MemberCategory[] dtoCategories() {
            return new MemberCategory[] {
                    MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                    MemberCategory.INVOKE_DECLARED_METHODS,
                    MemberCategory.DECLARED_FIELDS,
            };
        }
    }
}
