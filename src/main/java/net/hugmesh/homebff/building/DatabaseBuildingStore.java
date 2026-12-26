package net.hugmesh.homebff.building;

import java.util.List;

import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;

import io.r2dbc.spi.Readable;
import reactor.core.publisher.Mono;

/** The {@code building} table (changelog 001), over R2DBC. Every query is scoped to one domain. */
@Repository
public class DatabaseBuildingStore implements BuildingStore {

    private final DatabaseClient db;

    public DatabaseBuildingStore(DatabaseClient db) {
        this.db = db;
    }

    @Override
    public Mono<List<BuildingRecord>> all(String domain) {
        return db.sql("SELECT slug, name, address FROM building WHERE domain = :domain ORDER BY slug")
                .bind("domain", domain)
                .map(DatabaseBuildingStore::row)
                .all()
                .collectList();
    }

    /** One statement, so two people saving the same building at once cannot make two rows. */
    @Override
    public Mono<BuildingRecord> save(String domain, BuildingRecord b) {
        DatabaseClient.GenericExecuteSpec spec = db.sql("INSERT INTO building (domain, slug, name, address) "
                        + "VALUES (:domain, :slug, :name, :address) "
                        + "ON CONFLICT (domain, slug) DO UPDATE SET name = EXCLUDED.name, address = EXCLUDED.address "
                        + "RETURNING slug, name, address")
                .bind("domain", domain)
                .bind("slug", b.slug())
                .bind("name", b.name());
        spec = b.address() == null ? spec.bindNull("address", String.class) : spec.bind("address", b.address());
        return spec.map(DatabaseBuildingStore::row).one();
    }

    @Override
    public Mono<Boolean> delete(String domain, String slug) {
        return db.sql("DELETE FROM building WHERE domain = :domain AND slug = :slug")
                .bind("domain", domain)
                .bind("slug", slug)
                .fetch()
                .rowsUpdated()
                .map(n -> n > 0);
    }

    private static BuildingRecord row(Readable r) {
        return new BuildingRecord(r.get("slug", String.class), r.get("name", String.class),
                r.get("address", String.class));
    }
}
