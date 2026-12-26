package net.hugmesh.homebff.building;

import java.util.List;

import reactor.core.publisher.Mono;

/** The buildings a domain describes: their names and postal addresses. */
public interface BuildingStore {

    /** Every building this domain has described, sorted by slug. */
    Mono<List<BuildingRecord>> all(String domain);

    /** Adds the building, or changes its name and address when it is already there. */
    Mono<BuildingRecord> save(String domain, BuildingRecord building);

    /** Forgets the building's name and address; true if there was one to forget. */
    Mono<Boolean> delete(String domain, String slug);
}
