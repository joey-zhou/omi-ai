package io.github.joeyzhou.omi;

import io.github.joeyzhou.omi.config.OmiProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point for the self-hosted omi-ai backend.
 */
@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(OmiProperties.class)
public class OmiAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(OmiAiApplication.class, args);
    }
}
