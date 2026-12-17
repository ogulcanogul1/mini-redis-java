package io.github.ogulcanogul1.miniredis.storage;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.util.Numbers;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Immutable Redis Stream entry identifier of the form {@code <millis>-<seq>} (Faz 11.5). Both
 * components are non-negative 64-bit signed integers ordered lexicographically by {@code millis}
 * then {@code seq}.
 */
public record StreamId(long millis, long seq) implements Comparable<StreamId> {

    /** Sentinel ID {@code 0-0} representing an empty stream's initial high-water mark. */
    public static final StreamId ZERO = new StreamId(0L, 0L);

    /** Inclusive lower bound for {@code XRANGE -}. */
    public static final StreamId MIN = ZERO;

    /** Inclusive upper bound for {@code XRANGE +}. */
    public static final StreamId MAX = new StreamId(Long.MAX_VALUE, Long.MAX_VALUE);

    private static final Bytes DASH = Bytes.ascii("-");
    private static final Bytes PLUS = Bytes.ascii("+");

    public StreamId {
        if (millis < 0 || seq < 0) {
            throw new IllegalArgumentException("stream ID components must be non-negative: " + millis + "-" + seq);
        }
    }

    /**
     * Parses a strict {@code <millis>-<seq>} identifier for {@code XADD}. Rejects missing hyphens,
     * negative numbers, leading zeros (other than {@code 0}), and overflow.
     */
    public static Optional<StreamId> parse(Bytes raw) {
        Objects.requireNonNull(raw, "raw");
        byte[] data = raw.toByteArray();
        int dash = indexOf(data, (byte) '-');
        if (dash <= 0 || dash == data.length - 1) {
            return Optional.empty();
        }
        OptionalLong ms = Numbers.parseLong(data, 0, dash);
        OptionalLong seq = Numbers.parseLong(data, dash + 1, data.length);
        if (ms.isEmpty() || seq.isEmpty() || ms.getAsLong() < 0 || seq.getAsLong() < 0) {
            return Optional.empty();
        }
        return Optional.of(new StreamId(ms.getAsLong(), seq.getAsLong()));
    }

    /**
     * Parses an {@code XRANGE} boundary: {@code -}, {@code +}, {@code <millis>} (expanded to {@code
     * 0} for start or {@link Long#MAX_VALUE} for end), or {@code <millis>-<seq>}.
     */
    public static Optional<StreamId> parseRangeBound(Bytes raw, boolean isStart) {
        Objects.requireNonNull(raw, "raw");
        if (raw.equals(DASH)) {
            return Optional.of(MIN);
        }
        if (raw.equals(PLUS)) {
            return Optional.of(MAX);
        }
        byte[] data = raw.toByteArray();
        if (indexOf(data, (byte) '-') < 0) {
            OptionalLong ms = Numbers.parseLong(data, 0, data.length);
            if (ms.isEmpty() || ms.getAsLong() < 0) {
                return Optional.empty();
            }
            return Optional.of(new StreamId(ms.getAsLong(), isStart ? 0L : Long.MAX_VALUE));
        }
        return parse(raw);
    }

    private static int indexOf(byte[] data, byte target) {
        for (int i = 0; i < data.length; i++) {
            if (data[i] == target) {
                return i;
            }
        }
        return -1;
    }

    /** Encodes this ID as ASCII {@code <millis>-<seq>} bytes. */
    public Bytes toBytes() {
        return Bytes.ascii(toString());
    }

    @Override
    public int compareTo(StreamId other) {
        int cmp = Long.compare(this.millis, other.millis);
        return cmp != 0 ? cmp : Long.compare(this.seq, other.seq);
    }

    @Override
    public String toString() {
        return millis + "-" + seq;
    }
}
