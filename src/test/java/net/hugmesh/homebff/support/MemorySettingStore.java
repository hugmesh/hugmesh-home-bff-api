package net.hugmesh.homebff.support;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import net.hugmesh.homebff.domain.HomeSettingStore;
import reactor.core.publisher.Mono;

/** A {@link HomeSettingStore} in memory, counting reads, for tests that need no database. */
public class MemorySettingStore implements HomeSettingStore {

    private final Map<String, Setting> rows = new HashMap<>();
    public final AtomicInteger reads = new AtomicInteger();
    public RuntimeException failure;

    @Override
    public synchronized Mono<Setting> read(String name) {
        reads.incrementAndGet();
        if (failure != null) {
            return Mono.error(failure);
        }
        return Mono.justOrEmpty(rows.get(name));
    }

    @Override
    public synchronized Mono<Void> save(String name, String value, String updatedBy) {
        rows.put(name, new Setting(value));
        return Mono.empty();
    }

    @Override
    public synchronized Mono<Boolean> saveIfAbsent(String name, String value, String updatedBy) {
        return Mono.just(rows.putIfAbsent(name, new Setting(value)) == null);
    }

    /** Sets a row directly, as another replica's write would. */
    public synchronized void put(String name, String value) {
        rows.put(name, new Setting(value));
    }

    public synchronized boolean has(String name) {
        return rows.containsKey(name);
    }
}
