package app.goldexpay.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A journal entry as the outside world sees it. */
public record EntryView(UUID id, String reference, String description, Instant createdAt, List<Line> lines) {

    static EntryView of(JournalEntry entry) {
        List<Line> lines = entry.getPostings().stream()
                .map(p -> new Line(p.getAccount().getCode(), p.getDirection(), p.getAmount()))
                .toList();
        return new EntryView(entry.getId(), entry.getReference(), entry.getDescription(), entry.getCreatedAt(), lines);
    }
}
