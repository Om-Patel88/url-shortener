package com.ompatel.shortener;

import org.springframework.boot.SpringApplication;

/**
 * Runs the app against an embedded Postgres, so there is nothing to install.
 * Start it with: ./mvnw spring-boot:test-run
 */
public class LocalShortenerApplication {

    public static void main(String[] args) {
        SpringApplication.from(ShortenerApplication::main)
                .with(EmbeddedPostgresConfig.class)
                .run(args);
    }
}
