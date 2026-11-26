package app.goldexpay.api;

import app.goldexpay.ledger.AccountType;
import app.goldexpay.ledger.Balance;
import app.goldexpay.ledger.EntryView;
import app.goldexpay.ledger.LedgerService;
import app.goldexpay.ledger.LedgerService.AccountView;
import app.goldexpay.ledger.Line;
import app.goldexpay.ledger.TrialBalance;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ledger")
@Tag(name = "Ledger", description = "The double-entry books")
public class LedgerController {

    private final LedgerService ledger;

    public LedgerController(LedgerService ledger) {
        this.ledger = ledger;
    }

    @GetMapping("/accounts")
    @Operation(summary = "Every account with its balance")
    public List<AccountView> accounts() {
        return ledger.accounts();
    }

    @PostMapping("/accounts")
    @Operation(summary = "Open an account")
    public ResponseEntity<AccountView> open(@RequestBody NewAccount request) {
        ledger.openAccount(request.code(), request.name(), request.type(), request.currency());
        Balance balance = ledger.balance(request.code());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new AccountView(request.code(), request.name(), request.type(), balance));
    }

    @GetMapping("/accounts/{code}/balance")
    @Operation(summary = "One account's balance")
    public Balance balance(@PathVariable String code) {
        return ledger.balance(code);
    }

    @PostMapping("/entries")
    @Operation(summary = "Record a journal entry",
            description = "Debits must equal credits. Posting the same reference again returns the first entry.")
    public ResponseEntity<EntryView> post(@RequestBody NewEntry request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ledger.postOnce(request.reference(), request.description(), request.lines()));
    }

    @GetMapping("/entries")
    @Operation(summary = "The latest journal entries, newest first")
    public List<EntryView> recent(@RequestParam(defaultValue = "20") int limit) {
        return ledger.recentEntries(limit);
    }

    @GetMapping("/entries/{id}")
    @Operation(summary = "One journal entry")
    public EntryView entry(@PathVariable UUID id) {
        return ledger.entry(id);
    }

    @GetMapping("/trial-balance")
    @Operation(summary = "Total debits and total credits across the whole ledger")
    public TrialBalance trialBalance() {
        return ledger.trialBalance();
    }

    public record NewAccount(String code, String name, AccountType type, String currency) {
    }

    public record NewEntry(String reference, String description, List<Line> lines) {
    }
}
