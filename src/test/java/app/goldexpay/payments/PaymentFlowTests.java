package app.goldexpay.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import app.goldexpay.IntegrationTest;
import app.goldexpay.ledger.LedgerService;
import app.goldexpay.payments.PaymentService.Applied;
import app.goldexpay.provider.MobileMoneyProvider.ProviderCollection;
import app.goldexpay.provider.ProviderResult;
import app.goldexpay.provider.Signatures;
import app.goldexpay.simulator.Simulator.Mode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

class PaymentFlowTests extends IntegrationTest {

    private static final long K1500 = 150_000;

    @Autowired
    private PaymentService payments;

    @Autowired
    private LedgerService ledger;

    @Autowired
    private ReconciliationService reconciliation;

    @Autowired
    private Signatures signatures;

    @Value("${local.server.port}")
    private int port;

    private PaymentView pay(String key) {
        return payments.create(key, new NewPayment("RENT-" + key, "0977 123 456", K1500, "November rent"));
    }

    private PaymentStatus statusOf(PaymentView payment) {
        return payments.get(payment.id()).status();
    }

    private void waitFor(PaymentView payment, PaymentStatus expected) {
        await().atMost(Duration.ofSeconds(5)).until(() -> statusOf(payment) == expected);
    }

    private void waitUntilTheNetworkHasDecided(PaymentView payment) {
        await().atMost(Duration.ofSeconds(5)).until(() -> simulator.find(payment.id().toString())
                .map(found -> !ProviderCollection.PENDING.equals(found.getStatus())).orElse(false));
    }

    private long floatBalance() {
        return ledger.balance(SystemAccounts.MOMO_FLOAT).balance();
    }

    @Test
    void aPaymentTheCustomerApprovesIsRecordedInTheLedger() {
        PaymentView payment = pay("a1");
        assertThat(payment.payer()).isEqualTo("260977123456");

        waitFor(payment, PaymentStatus.SUCCEEDED);

        assertThat(floatBalance()).isEqualTo(K1500);
        assertThat(ledger.balance(SystemAccounts.MERCHANT_PAYABLE).balance()).isEqualTo(148_500);
        assertThat(ledger.balance(SystemAccounts.FEE_REVENUE).balance()).isEqualTo(1_500);
        assertThat(ledger.trialBalance().balanced()).isTrue();
        assertThat(reconciliation.run().clean()).isTrue();
    }

    @Test
    void sendingTheSameRequestTwiceMakesOnePaymentAndAsksTheCustomerOnce() {
        PaymentView first = pay("b1");
        PaymentView again = pay("b1");

        assertThat(again.id()).isEqualTo(first.id());
        waitFor(first, PaymentStatus.SUCCEEDED);
        assertThat(simulator.all()).hasSize(1);
        assertThat(floatBalance()).isEqualTo(K1500);
    }

    @Test
    void tenIdenticalRequestsAtOnceStillMakeOnePayment() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(10);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<UUID>> results = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return pay("b2").id();
            }));
        }
        go.countDown();
        UUID first = results.get(0).get();
        for (java.util.concurrent.Future<UUID> result : results) {
            assertThat(result.get()).isEqualTo(first);
        }
        pool.shutdown();

        waitFor(payments.get(first), PaymentStatus.SUCCEEDED);
        assertThat(jdbc.queryForObject("select count(*) from payment", Integer.class)).isEqualTo(1);
        assertThat(simulator.all()).hasSize(1);
        assertThat(floatBalance()).isEqualTo(K1500);
    }

    @Test
    void aKeyCannotBeReusedForADifferentPayment() {
        pay("c1");

        assertThatThrownBy(() -> payments.create("c1", new NewPayment("RENT-c1", "0977123456", 999, "Different amount")))
                .isInstanceOf(PaymentException.class).hasMessageContaining("already used");
    }

    @Test
    void aConfirmationSentTwiceIsRecordedOnce() {
        simulator.setMode(Mode.DUPLICATE);
        PaymentView payment = pay("d1");

        waitFor(payment, PaymentStatus.SUCCEEDED);
        await().atMost(Duration.ofSeconds(5))
                .until(() -> simulator.find(payment.id().toString()).orElseThrow().getConfirmationsSent() == 2);

        assertThat(floatBalance()).isEqualTo(K1500);
        assertThat(jdbc.queryForObject("select count(*) from journal_entry", Integer.class)).isEqualTo(1);
        assertThat(payments.get(payment.id()).events()).anyMatch(event -> event.kind().equals("REPEAT"));
    }

    @Test
    void aSecondConfirmationUnderADifferentEventIdIsAlsoRecordedOnce() {
        PaymentView payment = pay("d2");
        waitFor(payment, PaymentStatus.SUCCEEDED);

        Applied applied = payments.apply(new ProviderResult("some-other-event", payment.id().toString(), "SIM-X",
                ProviderCollection.SUCCESSFUL, null, K1500));

        assertThat(applied).isEqualTo(Applied.ALREADY_FINAL);
        assertThat(floatBalance()).isEqualTo(K1500);
    }

    @Test
    void aDeclinedPaymentFailsAndTouchesNoMoney() {
        simulator.setMode(Mode.DECLINE);
        PaymentView payment = pay("e1");

        waitFor(payment, PaymentStatus.FAILED);

        assertThat(payments.get(payment.id()).failureReason()).contains("declined");
        assertThat(floatBalance()).isZero();
        assertThat(reconciliation.run().clean()).isTrue();
    }

    @Test
    void whenTheConfirmationNeverArrivesTheBackgroundCheckFindsThePayment() {
        simulator.setMode(Mode.SILENT);
        PaymentView payment = pay("f1");
        waitUntilTheNetworkHasDecided(payment);

        // The customer has paid, but nobody told us.
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
        assertThat(reconciliation.run().issues()).anyMatch(issue -> issue.kind().equals("PAID_BUT_NOT_RECORDED"));

        assertThat(payments.checkOpen(true)).isEqualTo(1);

        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(floatBalance()).isEqualTo(K1500);
        assertThat(reconciliation.run().clean()).isTrue();
    }

    @Test
    void aPaymentNobodyAnswersExpires() throws Exception {
        simulator.setMode(Mode.MANUAL);
        PaymentView payment = pay("g1");
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);

        Thread.sleep(500); // longer than the 0.4 s the tests allow a customer
        payments.checkOpen(true);

        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.EXPIRED);
        assertThat(floatBalance()).isZero();
    }

    @Test
    void aCustomerWhoPaysAfterExpiryStillHasTheirMoneyRecorded() throws Exception {
        simulator.setMode(Mode.MANUAL);
        PaymentView payment = pay("h1");
        Thread.sleep(500);
        payments.checkOpen(true);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.EXPIRED);

        simulator.approve(payment.id().toString());

        waitFor(payment, PaymentStatus.SUCCEEDED);
        assertThat(floatBalance()).isEqualTo(K1500);
        assertThat(reconciliation.run().clean()).isTrue();
    }

    @Test
    void theNetworkStillRemembersWhoPaidAfterARestart() {
        PaymentView payment = pay("restart");
        waitFor(payment, PaymentStatus.SUCCEEDED);

        simulator.forgetMemory();

        assertThat(simulator.find(payment.id().toString())).isPresent();
        assertThat(reconciliation.run().clean()).isTrue();
    }

    @Test
    void whenTheNetworkIsDownThePaymentFailsAndTheCustomerIsNotAsked() {
        simulator.setMode(Mode.UNAVAILABLE);
        PaymentView payment = pay("i1");

        assertThat(payment.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(simulator.all()).isEmpty();
        assertThat(floatBalance()).isZero();
    }

    @Test
    void aFailureReportedAfterSuccessChangesNothingAndIsFlagged() {
        PaymentView payment = pay("j1");
        waitFor(payment, PaymentStatus.SUCCEEDED);

        Applied applied = payments.apply(new ProviderResult("contradiction", payment.id().toString(), "SIM-X",
                ProviderCollection.FAILED, "Reversed?", K1500));

        assertThat(applied).isEqualTo(Applied.NEEDS_REVIEW);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(floatBalance()).isEqualTo(K1500);
    }

    @Test
    void aConfirmationWithoutAValidSignatureIsRefused() throws Exception {
        simulator.setMode(Mode.MANUAL);
        PaymentView payment = pay("k1");
        String forged = """
                {"eventId":"forged-1","externalId":"%s","providerRef":"SIM-FAKE","status":"SUCCESSFUL","amount":%d}
                """.formatted(payment.id(), K1500);

        assertThat(postWebhook(forged, "not-the-real-signature")).isEqualTo(401);
        assertThat(postWebhook(forged, null)).isEqualTo(401);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.PENDING);
        assertThat(floatBalance()).isZero();

        // The same message, properly signed, is accepted.
        String signature = signatures.sign("forged-1", payment.id().toString(), "SUCCESSFUL", K1500);
        assertThat(postWebhook(forged, signature)).isEqualTo(200);
        assertThat(statusOf(payment)).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void badRequestsAreRefusedWithAReason() {
        assertThatThrownBy(() -> payments.create("l1", new NewPayment("R", "12345", K1500, null)))
                .isInstanceOf(PaymentException.class).hasMessageContaining("Zambian mobile number");
        assertThatThrownBy(() -> payments.create("l2", new NewPayment("R", "0977123456", 0, null)))
                .isInstanceOf(PaymentException.class).hasMessageContaining("more than zero");
        assertThatThrownBy(() -> payments.create(" ", new NewPayment("R", "0977123456", K1500, null)))
                .isInstanceOf(PaymentException.class).hasMessageContaining("Idempotency-Key");
        assertThat(payments.apply(new ProviderResult("e", UUID.randomUUID().toString(), "SIM-X",
                ProviderCollection.SUCCESSFUL, null, 1))).isEqualTo(Applied.UNKNOWN_PAYMENT);
    }

    private int postWebhook(String body, String signature) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/webhooks/mobile-money"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (signature != null) {
            request.header("X-Signature", signature);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
