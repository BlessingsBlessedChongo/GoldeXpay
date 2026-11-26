package app.goldexpay;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * A real PostgreSQL, started for the tests and thrown away afterwards.
 * It is downloaded as a library, so the tests need no Docker and no installed database,
 * and they exercise the same database rules (triggers, row locks) as production.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestDatabase {

    private static EmbeddedPostgres postgres;

    static synchronized DataSource start() {
        try {
            if (postgres == null) {
                postgres = EmbeddedPostgres.builder().start();
            }
            return postgres.getPostgresDatabase();
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    @Bean
    DataSource dataSource() {
        return start();
    }
}
