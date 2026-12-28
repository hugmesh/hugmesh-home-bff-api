package net.hugmesh.homebff.domain;

import reactor.core.publisher.Mono;

/** The named settings of this service (table {@code home_setting}). */
public interface HomeSettingStore {

    /** A stored setting. {@code value} may be null: the setting was chosen as "none". */
    record Setting(String value) { }

    /** The setting, or empty when nobody has chosen it yet. */
    Mono<Setting> read(String name);

    /** Writes the setting, replacing what was there. */
    Mono<Void> save(String name, String value, String updatedBy);

    /** Writes the setting only when there is no row for it yet. True when it wrote one. */
    Mono<Boolean> saveIfAbsent(String name, String value, String updatedBy);
}
