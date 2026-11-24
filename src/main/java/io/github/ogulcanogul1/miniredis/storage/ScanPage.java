package io.github.ogulcanogul1.miniredis.storage;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import java.util.List;
import java.util.Objects;

/** One incremental page returned by {@link Keyspace#scan(long, byte[], int)}. */
public record ScanPage(long nextCursor, List<Bytes> keys) {

    public ScanPage {
        keys = List.copyOf(Objects.requireNonNull(keys, "keys"));
    }
}
