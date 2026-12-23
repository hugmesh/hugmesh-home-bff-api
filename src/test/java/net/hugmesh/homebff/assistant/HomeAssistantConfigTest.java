package net.hugmesh.homebff.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The client is wired from the beans Spring Boot really provides, with and without a token. */
class HomeAssistantConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
            .withUserConfiguration(HomeAssistantConfig.class)
            .withPropertyValues("home.assistant.base-url=http://ha.test");

    @Test
    void startsWithoutAToken() {
        runner.run(c -> assertThat(c).hasNotFailed().hasSingleBean(HomeAssistantClient.class));
    }

    @Test
    void startsWithAToken() {
        runner.withPropertyValues("home.assistant.token=test-token")
                .run(c -> assertThat(c).hasNotFailed().getBean(HomeAssistantClient.class)
                        .isInstanceOf(WebClientHomeAssistantClient.class));
    }
}
