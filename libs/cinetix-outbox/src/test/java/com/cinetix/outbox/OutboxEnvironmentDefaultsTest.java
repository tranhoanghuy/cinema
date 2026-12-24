package com.cinetix.outbox;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.UrlResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** B-42: services get publisher confirms, returns and mandatory without touching their yml. */
class OutboxEnvironmentDefaultsTest {

    @Test
    void addsConfirmDefaults() {
        StandardEnvironment env = new StandardEnvironment();
        new OutboxEnvironmentDefaults().postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("spring.rabbitmq.publisher-confirm-type")).isEqualTo("correlated");
        assertThat(env.getProperty("spring.rabbitmq.publisher-returns")).isEqualTo("true");
        assertThat(env.getProperty("spring.rabbitmq.template.mandatory")).isEqualTo("true");
        // amqp-client waits 60 s by default; a black-holed broker would hold the relay's row locks that long.
        assertThat(env.getProperty("spring.rabbitmq.connection-timeout")).isEqualTo("5s");
    }

    @Test
    void serviceConfigWins() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("application.yml",
            Map.of("spring.rabbitmq.template.mandatory", "false")));
        new OutboxEnvironmentDefaults().postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("spring.rabbitmq.template.mandatory")).isEqualTo("false");
        assertThat(env.getProperty("spring.rabbitmq.publisher-confirm-type")).isEqualTo("correlated");
    }

    @Test
    void isRegisteredWithSpringBoot() throws Exception {
        // Several jars ship a spring.factories; look at each one rather than a merged view.
        boolean registered = false;
        var urls = getClass().getClassLoader().getResources("META-INF/spring.factories");
        while (urls.hasMoreElements()) {
            var props = PropertiesLoaderUtils.loadProperties(new UrlResource(urls.nextElement()));
            String value = props.getProperty(EnvironmentPostProcessor.class.getName(), "");
            registered |= value.contains(OutboxEnvironmentDefaults.class.getName());
        }
        assertThat(registered).isTrue();
    }
}
