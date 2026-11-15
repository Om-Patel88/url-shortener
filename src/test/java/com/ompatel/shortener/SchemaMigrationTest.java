package com.ompatel.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
@Import(EmbeddedPostgresConfig.class)
class SchemaMigrationTest {

    @Autowired
    JdbcClient jdbc;

    @Test
    void migrationsCreateTheTables() {
        Integer links = jdbc.sql("select count(*) from links").query(Integer.class).single();
        Integer clicks = jdbc.sql("select count(*) from clicks").query(Integer.class).single();
        assertThat(links).isZero();
        assertThat(clicks).isZero();
        assertThat(jdbc.sql("select version()").query(String.class).single()).startsWith("PostgreSQL");
    }
}
