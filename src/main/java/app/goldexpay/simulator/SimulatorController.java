package app.goldexpay.simulator;

import app.goldexpay.provider.MobileMoneyProvider.Accepted;
import app.goldexpay.provider.MobileMoneyProvider.CollectionRequest;
import app.goldexpay.provider.MobileMoneyProvider.ProviderCollection;
import app.goldexpay.simulator.Simulator.Mode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The simulator's own API. The first three routes are what a network offers its
 * integrators; the rest are the levers for making it misbehave.
 */
@RestController
@RequestMapping("/simulator")
@Tag(name = "Simulator", description = "The pretend mobile money network and its controls")
public class SimulatorController {

    private final Simulator simulator;

    public SimulatorController(Simulator simulator) {
        this.simulator = simulator;
    }

    @PostMapping("/collections")
    @Operation(summary = "Ask the network to collect money from a customer")
    public ResponseEntity<Accepted> request(@RequestBody CollectionRequest request) {
        Simulator.Collection collection = simulator.request(request.externalId(), request.payer(), request.amount(),
                request.callbackUrl());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new Accepted(collection.getProviderRef()));
    }

    @GetMapping("/collections")
    @Operation(summary = "Everything the network has on record")
    public List<ProviderCollection> all() {
        return simulator.all().stream().map(Simulator.Collection::toProviderCollection).toList();
    }

    @GetMapping("/collections/{externalId}")
    @Operation(summary = "What the network knows about one collection")
    public ResponseEntity<ProviderCollection> find(@PathVariable String externalId) {
        return simulator.find(externalId)
                .map(collection -> ResponseEntity.ok(collection.toProviderCollection()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/mode")
    @Operation(summary = "How the network treats new requests")
    public Map<String, Object> mode() {
        return Map.of("mode", simulator.mode(), "modes", Mode.values());
    }

    @PutMapping("/mode")
    @Operation(summary = "Change how the network treats new requests")
    public Map<String, Object> setMode(@RequestBody ModeChange change) {
        simulator.setMode(change.mode());
        return mode();
    }

    @PostMapping("/collections/{externalId}/approve")
    @Operation(summary = "The customer approves now")
    public ProviderCollection approve(@PathVariable String externalId) {
        return simulator.approve(externalId).toProviderCollection();
    }

    @PostMapping("/collections/{externalId}/decline")
    @Operation(summary = "The customer declines now")
    public ProviderCollection decline(@PathVariable String externalId) {
        return simulator.decline(externalId).toProviderCollection();
    }

    @PostMapping("/collections/{externalId}/resend")
    @Operation(summary = "Send the same confirmation again")
    public ProviderCollection resend(@PathVariable String externalId) {
        return simulator.resend(externalId).toProviderCollection();
    }

    @ExceptionHandler(Simulator.NetworkDownException.class)
    ResponseEntity<Map<String, String>> down() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", "The network is down."));
    }

    @ExceptionHandler(Simulator.UnknownCollectionException.class)
    ResponseEntity<Map<String, String>> unknown() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "The network has no such collection."));
    }

    public record ModeChange(Mode mode) {
    }
}
