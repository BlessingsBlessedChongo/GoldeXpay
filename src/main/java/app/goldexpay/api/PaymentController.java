package app.goldexpay.api;

import app.goldexpay.payments.NewPayment;
import app.goldexpay.payments.PaymentService;
import app.goldexpay.payments.PaymentView;
import app.goldexpay.payments.ReconciliationService;
import app.goldexpay.provider.ProviderResult;
import app.goldexpay.provider.Signatures;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Payments", description = "Collect money from a mobile money wallet")
public class PaymentController {

    private final PaymentService payments;
    private final ReconciliationService reconciliation;
    private final Signatures signatures;

    public PaymentController(PaymentService payments, ReconciliationService reconciliation, Signatures signatures) {
        this.payments = payments;
        this.reconciliation = reconciliation;
        this.signatures = signatures;
    }

    @PostMapping("/payments")
    @Operation(summary = "Start a payment",
            description = "Send a unique Idempotency-Key. Sending the same request again with the same key "
                    + "returns the same payment and never asks the customer twice.")
    public ResponseEntity<PaymentView> create(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                              @RequestBody NewPayment request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(payments.create(idempotencyKey, request));
    }

    @GetMapping("/payments")
    @Operation(summary = "The latest 50 payments, newest first")
    public List<PaymentView> recent() {
        return payments.recent();
    }

    @GetMapping("/payments/{id}")
    @Operation(summary = "One payment and its story")
    public PaymentView get(@PathVariable UUID id) {
        return payments.get(id);
    }

    @PostMapping("/payments/check")
    @Operation(summary = "Ask the network about every open payment now",
            description = "The background check does this by itself every few seconds; this runs it on demand.")
    public Map<String, Integer> check() {
        return Map.of("changed", payments.checkOpen(true));
    }

    @PostMapping("/webhooks/mobile-money")
    @Operation(summary = "Where the network sends its confirmations",
            description = "Must carry an X-Signature header made with the shared secret.")
    public ResponseEntity<Map<String, String>> confirmation(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestBody ProviderResult result) {
        if (!signatures.matches(signature, result.eventId(), result.externalId(), result.status(), result.amount())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "The signature does not match."));
        }
        return ResponseEntity.ok(Map.of("outcome", payments.apply(result).name()));
    }

    @GetMapping("/reconciliation")
    @Operation(summary = "Check that the network, the payments and the ledger agree")
    public ReconciliationService.Report reconcile() {
        return reconciliation.run();
    }
}
