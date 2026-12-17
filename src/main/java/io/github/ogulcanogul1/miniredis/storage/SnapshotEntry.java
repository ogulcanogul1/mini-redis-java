package io.github.ogulcanogul1.miniredis.storage;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import java.util.List;
import java.util.Objects;

/**
 * Immutable shallow-copy snapshot of one {@link Keyspace} entry (K5). {@link Bytes} payloads are
 * immutable and shared without copying underlying byte arrays; mutable collection shells are
 * copied under lock (K3).
 */
public record SnapshotEntry(Bytes key, long expireAtMillis, Value value) {

    public SnapshotEntry {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
    }

    /** Polymorphic immutable value representation for RDB snapshots. */
    public sealed interface Value permits StringVal, ListVal, HashVal, SetVal, ZSetVal, BloomVal, StreamVal {}

    public record StringVal(Bytes value) implements Value {
        public StringVal {
            Objects.requireNonNull(value, "value");
        }
    }

    public record ListVal(List<Bytes> elements) implements Value {
        public ListVal {
            elements = List.copyOf(elements);
        }
    }

    public record HashVal(List<Bytes> fieldsAndValues) implements Value {
        public HashVal {
            fieldsAndValues = List.copyOf(fieldsAndValues);
        }
    }

    public record SetVal(List<Bytes> members) implements Value {
        public SetVal {
            members = List.copyOf(members);
        }
    }

    public record ZSetVal(List<ZSetEntry> entries) implements Value {
        public ZSetVal {
            entries = List.copyOf(entries);
        }
    }

    public record BloomVal(int bitSize, int hashFunctions, List<Long> words) implements Value {
        public BloomVal {
            if (bitSize <= 0 || (bitSize & 63) != 0) {
                throw new IllegalArgumentException("bitSize must be a positive multiple of 64, got " + bitSize);
            }
            if (hashFunctions < 1) {
                throw new IllegalArgumentException("hashFunctions must be >= 1, got " + hashFunctions);
            }
            words = List.copyOf(words);
            if (words.size() != bitSize / 64) {
                throw new IllegalArgumentException("words size does not match bitSize / 64");
            }
        }
    }

    public record StreamVal(StreamId lastId, List<StreamEntry> entries) implements Value {
        public StreamVal {
            Objects.requireNonNull(lastId, "lastId");
            entries = List.copyOf(entries);
        }
    }
}
