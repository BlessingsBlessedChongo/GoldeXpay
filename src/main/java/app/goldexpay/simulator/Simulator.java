package app.goldexpay.simulator;

import app.goldexpay.provider.MobileMoneyProvider.ProviderCollection;
import app.goldexpay.provider.ProviderResult;
import app.goldexpay.provider.Signatures;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * A pretend mobile money network.
 *
 * <p>It behaves like the real thing, including the awkward parts, and it does so
 * on demand: you choose how it treats the next payments by setting its mode.
 * That is what makes every failure in the payment flow testable and showable.
 * Its records are the network's, not ours: they live in a table of their own that
 * the payment code never reads, so the service still has to ask over HTTP. Keeping
 * them in a table means a restart does not make the network forget who has paid.
 */
@Component
public class Simulator {

    /** How the network treats each new collection request. */
    public enum Mode {
        /** The customer approves. One confirmation is sent. */
        APPROVE,
        /** The customer declines or enters the wrong PIN. */
        DECLINE,
        /** Nothing happens until someone presses Approve or Decline on the control screen. */
        MANUAL,
        /** The customer approves, and the network sends the same confirmation twice. */
        DUPLICATE,
        /** The customer approves, but the confirmation is never sent. */
        SILENT,
        /** The network is down and refuses every request. */
        UNAVAILABLE
    }

    private static final Logger log = LoggerFactory.getLogger(Simulator.class);

    private final Map<String, Collection> byExternalId = new ConcurrentHashMap<>();
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "simulator");
        thread.setDaemon(true);
        return thread;
    });
    private final RestClient http = RestClient.create();
    private final Signatures signatures;
    private final long delayMs;
    private final JdbcTemplate jdbc;
    private volatile Mode mode = Mode.APPROVE;
    private volatile boolean loaded;

    public Simulator(Signatures signatures, DataSource dataSource,
            @Value("${goldexpay.simulator.delay-ms:1500}") long delayMs) {
        this.signatures = signatures;
        this.jdbc = new JdbcTemplate(dataSource);
        this.delayMs = delayMs;
    }

    public Mode mode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode;
    }

    /** A request to collect money. Asking twice for the same external id gives the same collection. */
    public Collection request(String externalId, String payer, long amount, String callbackUrl) {
        load();
        Mode current = mode;
        if (current == Mode.UNAVAILABLE) {
            throw new NetworkDownException();
        }
        Collection fresh = new Collection(externalId, "SIM-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                payer, amount, callbackUrl);
        Collection existing = byExternalId.putIfAbsent(externalId, fresh);
        if (existing != null) {
            return existing;
        }
        jdbc.update("insert into simulator_collection (external_id, provider_ref, payer, amount, callback_url, status) "
                + "values (?, ?, ?, ?, ?, ?) on conflict (external_id) do nothing",
                fresh.externalId, fresh.providerRef, fresh.payer, fresh.amount, fresh.callbackUrl, fresh.status);
        switch (current) {
            case APPROVE -> later(() -> settle(fresh, ProviderCollection.SUCCESSFUL, null, 1));
            case DECLINE -> later(() -> settle(fresh, ProviderCollection.FAILED, "The customer declined or entered the wrong PIN.", 1));
            case DUPLICATE -> later(() -> settle(fresh, ProviderCollection.SUCCESSFUL, null, 2));
            case SILENT -> later(() -> settle(fresh, ProviderCollection.SUCCESSFUL, null, 0));
            default -> { /* MANUAL: wait for a button */ }
        }
        return fresh;
    }

    public Optional<Collection> find(String externalId) {
        load();
        return Optional.ofNullable(byExternalId.get(externalId));
    }

    public List<Collection> all() {
        load();
        return new ArrayList<>(byExternalId.values());
    }

    /** The customer approves now. */
    public Collection approve(String externalId) {
        Collection collection = required(externalId);
        settle(collection, ProviderCollection.SUCCESSFUL, null, 1);
        return collection;
    }

    /** The customer declines now. */
    public Collection decline(String externalId) {
        Collection collection = required(externalId);
        settle(collection, ProviderCollection.FAILED, "The customer declined or entered the wrong PIN.", 1);
        return collection;
    }

    /** Sends the confirmation again, exactly as before. */
    public Collection resend(String externalId) {
        Collection collection = required(externalId);
        if (!ProviderCollection.PENDING.equals(collection.status)) {
            callback(collection);
        }
        return collection;
    }

    /** Forgets everything. Used between tests and by the control screen's reset. */
    public void reset() {
        jdbc.update("delete from simulator_collection");
        byExternalId.clear();
        mode = Mode.APPROVE;
    }

    /** Drops what is held in memory, as a restart would. The records are read back on the next use. */
    public synchronized void forgetMemory() {
        byExternalId.clear();
        loaded = false;
    }

    /** Reads the network's records back after a start. Done on first use, once the tables exist. */
    private void load() {
        if (loaded) {
            return;
        }
        synchronized (this) {
            if (loaded) {
                return;
            }
            jdbc.query("select external_id, provider_ref, payer, amount, callback_url, status, reason, confirmations_sent "
                    + "from simulator_collection", row -> {
                Collection stored = new Collection(row.getString("external_id"), row.getString("provider_ref"),
                        row.getString("payer"), row.getLong("amount"), row.getString("callback_url"));
                stored.status = row.getString("status");
                stored.reason = row.getString("reason");
                stored.confirmationsSent = row.getInt("confirmations_sent");
                byExternalId.putIfAbsent(stored.externalId, stored);
            });
            loaded = true;
        }
    }

    private void save(Collection collection) {
        jdbc.update("update simulator_collection set status = ?, reason = ?, confirmations_sent = ? where external_id = ?",
                collection.status, collection.reason, collection.confirmationsSent, collection.externalId);
    }

    private Collection required(String externalId) {
        load();
        Collection collection = byExternalId.get(externalId);
        if (collection == null) {
            throw new UnknownCollectionException();
        }
        return collection;
    }

    private void later(Runnable task) {
        worker.schedule(task, delayMs, TimeUnit.MILLISECONDS);
    }

    /** Decides the outcome once, then tells the caller the given number of times. */
    private void settle(Collection collection, String status, String reason, int confirmations) {
        synchronized (collection) {
            if (!ProviderCollection.PENDING.equals(collection.status)) {
                return; // already decided; a network never changes its mind
            }
            collection.status = status;
            collection.reason = reason;
            save(collection);
        }
        for (int i = 0; i < confirmations; i++) {
            callback(collection);
        }
    }

    private void callback(Collection collection) {
        String eventId = collection.providerRef + ":" + collection.status;
        ProviderResult result = new ProviderResult(eventId, collection.externalId, collection.providerRef,
                collection.status, collection.reason, collection.amount);
        String signature = signatures.sign(eventId, collection.externalId, collection.status, collection.amount);
        try {
            http.post().uri(collection.callbackUrl).header("X-Signature", signature).body(result)
                    .retrieve().toBodilessEntity();
            collection.confirmationsSent++;
            save(collection);
        } catch (RuntimeException failed) {
            log.warn("Confirmation for {} could not be delivered: {}", collection.externalId, failed.getMessage());
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    /** One collection as the network remembers it. */
    public static final class Collection {
        private final String externalId;
        private final String providerRef;
        private final String payer;
        private final long amount;
        private final String callbackUrl;
        private volatile String status = ProviderCollection.PENDING;
        private volatile String reason;
        private volatile int confirmationsSent;

        Collection(String externalId, String providerRef, String payer, long amount, String callbackUrl) {
            this.externalId = externalId;
            this.providerRef = providerRef;
            this.payer = payer;
            this.amount = amount;
            this.callbackUrl = callbackUrl;
        }

        public String getExternalId() { return externalId; }
        public String getProviderRef() { return providerRef; }
        public String getPayer() { return payer; }
        public long getAmount() { return amount; }
        public String getStatus() { return status; }
        public String getReason() { return reason; }
        public int getConfirmationsSent() { return confirmationsSent; }

        public ProviderCollection toProviderCollection() {
            return new ProviderCollection(externalId, providerRef, payer, amount, status, reason);
        }
    }

    public static class NetworkDownException extends RuntimeException {
    }

    public static class UnknownCollectionException extends RuntimeException {
    }
}
