package app.goldexpay.ledger;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The books.
 *
 * <p>Three promises, each also enforced by the database (see V1__ledger.sql):
 * <ol>
 *   <li>every entry balances: its debits equal its credits;</li>
 *   <li>the same event is recorded once, however many times it is sent;</li>
 *   <li>nothing recorded is ever changed or deleted.</li>
 * </ol>
 */
@Service
public class LedgerService {

    private static final Comparator<Line> LINE_ORDER = Comparator
            .comparing(Line::accountCode).thenComparing(Line::direction).thenComparingLong(Line::amount);

    private final AccountRepository accounts;
    private final JournalEntryRepository entries;
    private final PostingRepository postings;
    private final TransactionTemplate transaction;

    @PersistenceContext
    private EntityManager entityManager;

    public LedgerService(AccountRepository accounts, JournalEntryRepository entries, PostingRepository postings,
                         PlatformTransactionManager transactionManager) {
        this.accounts = accounts;
        this.entries = entries;
        this.postings = postings;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public Account openAccount(String code, String name, AccountType type, String currency) {
        if (code == null || !code.matches("[A-Z0-9_:.-]{2,60}")) {
            throw LedgerException.invalid("An account code is 2 to 60 capital letters, digits or _ : . -");
        }
        if (name == null || name.isBlank()) {
            throw LedgerException.invalid("Give the account a name.");
        }
        if (type == null) {
            throw LedgerException.invalid("Choose the account type.");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw LedgerException.invalid("The currency is a three-letter code such as ZMW.");
        }
        if (accounts.findByCode(code).isPresent()) {
            throw LedgerException.conflict("Account " + code + " already exists.");
        }
        Account account = new Account(code, name.trim(), type, currency);
        entityManager.persist(account);
        return account;
    }

    /** Opens the account if it is not there yet. Safe to call on every start-up. */
    @Transactional
    public Account ensureAccount(String code, String name, AccountType type, String currency) {
        return accounts.findByCode(code).orElseGet(() -> openAccount(code, name, type, currency));
    }

    /**
     * Records an entry as part of the caller's transaction, so the entry and whatever
     * caused it (a payment turning successful, say) are saved together or not at all.
     *
     * <p>Posting the same reference with the same lines again returns the first entry
     * and changes nothing.
     */
    @Transactional
    public EntryView post(String reference, String description, List<Line> lines) {
        return doPost(reference, description, lines);
    }

    /**
     * The same as {@link #post}, for callers with no transaction of their own.
     * Also wins the race where two identical requests arrive in the same instant:
     * the database lets one in, and the other is given the entry that got there first.
     */
    public EntryView postOnce(String reference, String description, List<Line> lines) {
        try {
            return transaction.execute(status -> doPost(reference, description, lines));
        } catch (DataIntegrityViolationException | ConstraintViolationException raced) {
            // The unique rule on the reference stopped a second copy. Hand back the first.
            return transaction.execute(status -> existing(reference, lines).orElseThrow(() -> raced));
        }
    }

    private EntryView doPost(String reference, String description, List<Line> lines) {
        if (reference == null || reference.isBlank() || reference.length() > 120) {
            throw LedgerException.invalid("Give the entry a reference of up to 120 characters.");
        }
        if (description == null || description.isBlank()) {
            throw LedgerException.invalid("Say what the entry is for.");
        }
        if (lines == null || lines.size() < 2) {
            throw LedgerException.invalid("An entry needs at least two lines: money always moves from one account to another.");
        }
        for (Line line : lines) {
            if (line.accountCode() == null || line.direction() == null) {
                throw LedgerException.invalid("Every line needs an account and a direction.");
            }
            if (line.amount() <= 0) {
                throw LedgerException.invalid("Every amount must be more than zero.");
            }
        }

        Optional<EntryView> already = existing(reference, lines);
        if (already.isPresent()) {
            return already.get();
        }

        long debits = total(lines, Direction.DEBIT);
        long credits = total(lines, Direction.CREDIT);
        if (debits != credits) {
            throw LedgerException.invalid("The entry does not balance: debits are " + debits + " and credits are " + credits + ".");
        }

        Set<String> codes = lines.stream().map(Line::accountCode).collect(Collectors.toSet());
        Map<String, Account> byCode = accounts.findByCodeIn(codes).stream()
                .collect(Collectors.toMap(Account::getCode, Function.identity()));
        for (String code : codes) {
            if (!byCode.containsKey(code)) {
                throw LedgerException.notFound("There is no account " + code + ".");
            }
        }
        Set<String> currencies = new HashSet<>();
        byCode.values().forEach(account -> currencies.add(account.getCurrency()));
        if (currencies.size() > 1) {
            throw LedgerException.invalid("All accounts in one entry must use the same currency.");
        }

        JournalEntry entry = new JournalEntry(reference, description.trim());
        for (Line line : lines) {
            entry.add(byCode.get(line.accountCode()), line.direction(), line.amount());
        }
        entityManager.persist(entry);
        entityManager.flush();
        return EntryView.of(entry);
    }

    /** The entry already recorded under this reference, if it says the same thing. */
    private Optional<EntryView> existing(String reference, List<Line> lines) {
        return entries.findByReference(reference).map(entry -> {
            EntryView view = EntryView.of(entry);
            if (!sorted(view.lines()).equals(sorted(lines))) {
                throw LedgerException.conflict("Reference " + reference + " was already used for a different entry.");
            }
            return view;
        });
    }

    private static List<Line> sorted(List<Line> lines) {
        return lines.stream().sorted(LINE_ORDER).toList();
    }

    private static long total(List<Line> lines, Direction direction) {
        return lines.stream().filter(line -> line.direction() == direction).mapToLong(Line::amount).sum();
    }

    @Transactional(readOnly = true)
    public EntryView entry(UUID id) {
        return entries.findWithPostings(id).map(EntryView::of)
                .orElseThrow(() -> LedgerException.notFound("There is no entry " + id + "."));
    }

    @Transactional(readOnly = true)
    public List<EntryView> recentEntries(int limit) {
        int size = Math.max(1, Math.min(limit, 100));
        return entries.findAll(PageRequest.of(0, size, Sort.by(Sort.Direction.DESC, "createdAt")))
                .stream().map(EntryView::of).toList();
    }

    @Transactional(readOnly = true)
    public Balance balance(String code) {
        Account account = accounts.findByCode(code)
                .orElseThrow(() -> LedgerException.notFound("There is no account " + code + "."));
        return balanceOf(account);
    }

    @Transactional(readOnly = true)
    public List<AccountView> accounts() {
        return accounts.findAll(Sort.by("code")).stream()
                .map(account -> new AccountView(account.getCode(), account.getName(), account.getType(), balanceOf(account)))
                .toList();
    }

    @Transactional(readOnly = true)
    public TrialBalance trialBalance() {
        return new TrialBalance(postings.total(Direction.DEBIT), postings.total(Direction.CREDIT));
    }

    private Balance balanceOf(Account account) {
        long debits = postings.totalFor(account.getId(), Direction.DEBIT);
        long credits = postings.totalFor(account.getId(), Direction.CREDIT);
        long balance = account.getType().normalSide() == Direction.DEBIT ? debits - credits : credits - debits;
        return new Balance(account.getCode(), account.getCurrency(), debits, credits, balance);
    }

    public record AccountView(String code, String name, AccountType type, Balance balance) {
    }
}
