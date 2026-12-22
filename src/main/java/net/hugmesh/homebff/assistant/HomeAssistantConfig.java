package net.hugmesh.homebff.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClient;
import net.hugmesh.commons.web.ApiException;
import reactor.core.publisher.Mono;

/**
 * Wires the Home Assistant client. With no token configured the BFF still starts and answers
 * 503 on anything that needs Home Assistant, so a deployment whose Home Assistant is not set up
 * yet is honest about it instead of failing to boot.
 */
@Configuration(proxyBeanMethods = false)
public class HomeAssistantConfig {

    @Bean
    HomeAssistantClient homeAssistantClient(
            @Value("${home.assistant.base-url}") String baseUrl,
            @Value("${home.assistant.token:}") String token,
            ObjectMapper mapper) {
        if (token == null || token.isBlank()) {
            return () -> Mono.error(ApiException.serviceUnavailable(
                    "Home Assistant is not connected to this deployment yet: no access token is configured."));
        }
        WebClient client = WebClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .build();
        return new WebClientHomeAssistantClient(client, mapper);
    }
}
