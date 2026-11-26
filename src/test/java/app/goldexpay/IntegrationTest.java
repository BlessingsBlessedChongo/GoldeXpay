package app.goldexpay;

import app.goldexpay.payments.SystemAccounts;
import app.goldexpay.simulator.Simulator;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * The whole service, running on a random port against a real PostgreSQL.
 * Each test starts with empty books and a well-behaved network.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabase.class)
@TestPropertySource(properties = {
        "goldexpay.simulator.delay-ms=40",
        // The background check is run by hand in the tests, so they decide when it happens.
        "goldexpay.payments.check-interval-ms=3600000",
        "goldexpay.payments.expire-after=PT0.4S",
        "goldexpay.webhook-secret=test-secret"
})
public abstract class IntegrationTest {

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected Simulator simulator;

    @Autowired
    private SystemAccounts systemAccounts;

    @BeforeEach
    void emptyBooks() {
        // TRUNCATE is the one thing the "never change the ledger" triggers let through, and only tests use it.
        jdbc.execute("truncate table payment_event, provider_event, payment, posting, journal_entry, account cascade");
        simulator.reset();
        systemAccounts.ensure();
    }
}
