package net.hugmesh.homebff.domain;

import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;

import reactor.core.publisher.Mono;

/** {@link HomeSettingStore} over the {@code home_setting} table (changelog 002). */
@Repository
public class DatabaseHomeSettingStore implements HomeSettingStore {

    private final DatabaseClient db;

    public DatabaseHomeSettingStore(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<Setting> read(String name) {
        return db.sql("SELECT value FROM home_setting WHERE name = :name")
                .bind("name", name)
                .map(r -> new Setting(r.get("value", String.class)))
                .one();
    }

    @Override
    public Mono<Void> save(String name, String value, String updatedBy) {
        return bound("INSERT INTO home_setting (name, value, updated_by, updated_at) "
                + "VALUES (:name, :value, :by, now()) "
                + "ON CONFLICT (name) DO UPDATE SET value = EXCLUDED.value, updated_by = EXCLUDED.updated_by, "
                + "updated_at = now()", name, value, updatedBy)
                .fetch().rowsUpdated().then();
    }

    @Override
    public Mono<Boolean> saveIfAbsent(String name, String value, String updatedBy) {
        return bound("INSERT INTO home_setting (name, value, updated_by, updated_at) "
                + "VALUES (:name, :value, :by, now()) ON CONFLICT (name) DO NOTHING", name, value, updatedBy)
                .fetch().rowsUpdated().map(n -> n > 0);
    }

    private DatabaseClient.GenericExecuteSpec bound(String sql, String name, String value, String updatedBy) {
        DatabaseClient.GenericExecuteSpec spec = db.sql(sql).bind("name", name);
        spec = value == null ? spec.bindNull("value", String.class) : spec.bind("value", value);
        return updatedBy == null ? spec.bindNull("by", String.class) : spec.bind("by", updatedBy);
    }
}
