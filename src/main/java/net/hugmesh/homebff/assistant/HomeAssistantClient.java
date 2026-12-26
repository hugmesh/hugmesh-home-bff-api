package net.hugmesh.homebff.assistant;

import java.util.List;

import reactor.core.publisher.Mono;

/** What the BFF needs from Home Assistant. The only thing in this service that talks to it. */
public interface HomeAssistantClient {

    /** Every room (area) Home Assistant knows, with its building label and its floor's id and name. */
    Mono<List<Room>> rooms();
}
