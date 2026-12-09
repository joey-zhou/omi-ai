package io.github.joeyzhou.omi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the self-hosted omi-ai backend.
 */
@SpringBootApplication
public class OmiAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(OmiAiApplication.class, args);
    }
}
