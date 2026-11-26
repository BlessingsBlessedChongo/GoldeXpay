package app.goldexpay.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.goldexpay.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LedgerTests extends IntegrationTest {

    @Autowired
    private LedgerService ledger;

    @BeforeEach
    void accounts() {
        ledger.openAccount("CASH", "Cash", AccountType.ASSET, "ZMW");
        ledger.openAccount("SALES", "Sales", AccountType.REVENUE, "ZMW");
        ledger.openAccount("TAX", "Tax owed", AccountType.LIABILITY, "ZMW");
    }

    @Test
    void aBalancedEntryMovesMoneyBetweenAccounts() {
        ledger.postOnce("sale-1", "A sale", List.of(
                Line.debit("CASH", 11_600), Line.credit("SALES", 10_000), Line.credit("TAX", 1_600)));

        assertThat(ledger.balance("CASH").balance()).isEqualTo(11_600);
        assertThat(ledger.balance("SALES").balance()).isEqualTo(10_000);
        assertThat(ledger.balance("TAX").balance()).isEqualTo(1_600);
        assertThat(ledger.trialBalance().balanced()).isTrue();
    }

    @Test
    void anEntryThatDoesNotBalanceIsRefused() {
        assertThatThrownBy(() -> ledger.postOnce("bad-1", "Lopsided", List.of(
                Line.debit("CASH", 10_000), Line.credit("SALES", 9_999))))
                .isInstanceOf(LedgerException.class).hasMessageContaining("does not balance");

        assertThat(ledger.balance("CASH").balance()).isZero();
    }

    @Test
    void anEntryNeedsTwoLinesPositiveAmountsAndRealAccounts() {
        assertThatThrownBy(() -> ledger.postOnce("x-1", "One line", List.of(Line.debit("CASH", 100))))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> ledger.postOnce("x-2", "Zero", List.of(Line.debit("CASH", 0), Line.credit("SALES", 0))))
                .isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> ledger.postOnce("x-3", "No such account", List.of(
                Line.debit("CASH", 100), Line.credit("NOWHERE", 100))))
                .isInstanceOf(LedgerException.class).hasMessageContaining("no account NOWHERE");
    }

    @Test
    void theSameReferenceIsRecordedOnce() {
        List<Line> lines = List.of(Line.debit("CASH", 5_000), Line.credit("SALES", 5_000));

        EntryView first = ledger.postOnce("sale-2", "A sale", lines);
        EntryView again = ledger.postOnce("sale-2", "A sale", lines);

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(ledger.balance("CASH").balance()).isEqualTo(5_000);
    }

    @Test
    void aReferenceCannotBeReusedForSomethingElse() {
        ledger.postOnce("sale-3", "A sale", List.of(Line.debit("CASH", 5_000), Line.credit("SALES", 5_000)));

        assertThatThrownBy(() -> ledger.postOnce("sale-3", "A sale", List.of(
                Line.debit("CASH", 7_000), Line.credit("SALES", 7_000))))
                .isInstanceOf(LedgerException.class).hasMessageContaining("already used");
    }

    @Test
    void twentyIdenticalRequestsAtOnceStillMakeOneEntry() throws Exception {
        List<Line> lines = List.of(Line.debit("CASH", 2_500), Line.credit("SALES", 2_500));
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<UUID>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return ledger.postOnce("rush-1", "Everyone at once", lines).id();
            }));
        }
        go.countDown();
        UUID first = results.get(0).get();
        for (Future<UUID> result : results) {
            assertThat(result.get()).isEqualTo(first);
        }
        pool.shutdown();

        assertThat(jdbc.queryForObject("select count(*) from journal_entry where reference = 'rush-1'", Integer.class))
                .isEqualTo(1);
        assertThat(ledger.balance("CASH").balance()).isEqualTo(2_500);
    }

    @Test
    void theDatabaseItselfRefusesToChangeOrDeleteHistory() {
        ledger.postOnce("sale-4", "A sale", List.of(Line.debit("CASH", 1_000), Line.credit("SALES", 1_000)));

        assertThatThrownBy(() -> jdbc.update("update posting set amount = 999999"))
                .hasMessageContaining("cannot be changed or deleted");
        assertThatThrownBy(() -> jdbc.update("delete from journal_entry"))
                .hasMessageContaining("cannot be changed or deleted");
        assertThat(ledger.balance("CASH").balance()).isEqualTo(1_000);
    }

    @Test
    void theDatabaseItselfRefusesAnEntryThatDoesNotBalance() {
        // Going around the service straight to the tables must fail too.
        UUID entry = UUID.randomUUID();
        UUID cash = jdbc.queryForObject("select id from account where code = 'CASH'", UUID.class);

        assertThatThrownBy(() -> jdbc.execute((java.sql.Connection connection) -> {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("insert into journal_entry (id, reference, description) values ('" + entry + "', 'sneaky', 'One-sided')");
                statement.execute("insert into posting (entry_id, account_id, direction, amount) values ('" + entry + "', '" + cash + "', 'DEBIT', 500)");
                connection.commit();
            } catch (java.sql.SQLException refused) {
                connection.rollback();
                throw refused;
            } finally {
                connection.setAutoCommit(true);
            }
            return null;
        })).hasMessageContaining("does not balance");

        assertThat(jdbc.queryForObject("select count(*) from journal_entry where reference = 'sneaky'", Integer.class))
                .isZero();
    }
}
