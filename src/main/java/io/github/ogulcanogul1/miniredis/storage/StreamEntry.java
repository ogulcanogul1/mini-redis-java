package io.github.ogulcanogul1.miniredis.storage;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import java.util.List;
import java.util.Objects;

/**
 * Immutable entry stored inside a Redis Stream: an ordered {@link StreamId} and a flat list of
 * alternating field and value {@link Bytes} (Faz 11.5).
 */
public record StreamEntry(StreamId id, List<Bytes> fieldsAndValues) {

    public StreamEntry {
        Objects.requireNonNull(id, "id");
        fieldsAndValues = List.copyOf(fieldsAndValues);
        if ((fieldsAndValues.size() & 1) != 0) {
            throw new IllegalArgumentException("fieldsAndValues must have even length, got " + fieldsAndValues.size());
        }
    }
}
