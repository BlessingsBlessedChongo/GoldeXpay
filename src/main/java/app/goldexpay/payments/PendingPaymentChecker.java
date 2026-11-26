package app.goldexpay.payments;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * The safety net. A confirmation can be lost on the way, so every few seconds
 * this asks the network about payments that have been quiet for too long.
 */
@Configuration
@EnableScheduling
public class PendingPaymentChecker {

    private static final Logger log = LoggerFactory.getLogger(PendingPaymentChecker.class);

    private final PaymentService payments;

    public PendingPaymentChecker(PaymentService payments) {
        this.payments = payments;
    }

    @Scheduled(fixedDelayString = "${goldexpay.payments.check-interval-ms}",
            initialDelayString = "${goldexpay.payments.check-interval-ms}")
    public void run() {
        try {
            int changed = payments.checkOpen(false);
            if (changed > 0) {
                log.info("Background check settled {} payment(s).", changed);
            }
        } catch (RuntimeException failed) {
            log.warn("Background check failed and will run again: {}", failed.getMessage());
        }
    }
}
