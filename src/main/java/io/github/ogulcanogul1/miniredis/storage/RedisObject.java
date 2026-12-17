package io.github.ogulcanogul1.miniredis.storage;

import io.github.ogulcanogul1.miniredis.ds.BloomFilter;
import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.ds.Dict;
import io.github.ogulcanogul1.miniredis.ds.SkipList;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Polymorphic value wrapper stored in a {@link Keyspace} (K9). Uses a sealed hierarchy so callers
 * dispatch with exhaustive {@code switch} pattern matching.
 *
 * <p>The single 64-bit {@code lru} word packs both approximate LRU and Redis-style LFU metadata so
 * object header overhead stays unchanged (24 bytes under 64-bit compressed oops):
 *
 * <ul>
 *   <li>Bits {@code 0..39} (40 bits): LRU timestamp in milliseconds ({@link #lru()}).
 *   <li>Bits {@code 40..47} (8 bits): Morris logarithmic LFU counter ({@code 0..255}, initialized
 *       to {@link #LFU_INIT_VAL}).
 *   <li>Bits {@code 48..63} (16 bits): Last decrement time (LDT) in minutes ({@code (nowMillis /
 *       60_000) & 0xFFFF}).
 * </ul>
 */
abstract sealed class RedisObject
        permits RedisObject.StringObj,
                RedisObject.ListObj,
                RedisObject.HashObj,
                RedisObject.SetObj,
                RedisObject.ZSetObj,
                RedisObject.BloomObj,
                RedisObject.StreamObj {

    static final int LFU_INIT_VAL = 5;
    static final int DEFAULT_LFU_LOG_FACTOR = 10;

    private static final long LRU_MILLIS_MASK = (1L << 40) - 1L;
    private static final int LFU_COUNTER_SHIFT = 40;
    private static final int LFU_LDT_SHIFT = 48;

    enum Type {
        STRING,
        LIST,
        HASH,
        SET,
        ZSET,
        BLOOM,
        STREAM
    }

    private volatile long lru;

    private RedisObject(long nowMillis) {
        this.lru = packLruAndLfu(nowMillis, LFU_INIT_VAL, lfuMinutes(nowMillis));
    }

    static RedisObject string(Bytes value, long nowMillis) {
        return new StringObj(value, nowMillis);
    }

    static ListObj list(long nowMillis) {
        return new ListObj(nowMillis);
    }

    static HashObj hash(long nowMillis) {
        return new HashObj(nowMillis);
    }

    static SetObj set(long nowMillis) {
        return new SetObj(nowMillis);
    }

    static ZSetObj zset(long nowMillis) {
        return new ZSetObj(nowMillis);
    }

    static BloomObj bloom(BloomFilter filter, long nowMillis) {
        return new BloomObj(filter, nowMillis);
    }

    static StreamObj stream(long nowMillis) {
        return new StreamObj(nowMillis);
    }

    abstract Type type();

    Bytes asString() {
        if (this instanceof StringObj s) {
            return s.value();
        }
        throw new IllegalStateException("expected STRING object, got " + type());
    }

    long lru() {
        return lru & LRU_MILLIS_MASK;
    }

    /**
     * Returns the decayed 8-bit Morris LFU counter at {@code nowMillis} (decremented by 1 for each
     * elapsed minute since the object's last access/decay timestamp).
     */
    int lfuCounter(long nowMillis) {
        long raw = this.lru;
        int counter = (int) ((raw >>> LFU_COUNTER_SHIFT) & 0xFFL);
        int ldt = (int) ((raw >>> LFU_LDT_SHIFT) & 0xFFFFL);
        int elapsed = lfuElapsedMinutes(lfuMinutes(nowMillis), ldt);
        return Math.max(0, counter - elapsed);
    }

    /**
     * Updates the approximate LRU timestamp and applies Redis-style LFU decay + logarithmic
     * probabilistic increment; benign race under read locks (K6).
     */
    void touch(long nowMillis) {
        touch(nowMillis, ThreadLocalRandom.current().nextDouble());
    }

    /** Package-private deterministic overload for unit testing Morris LFU updates. */
    void touch(long nowMillis, double randomSample) {
        int counter = lfuCounter(nowMillis);
        if (counter < 255) {
            int baseVal = Math.max(0, counter - LFU_INIT_VAL);
            double p = 1.0 / (baseVal * DEFAULT_LFU_LOG_FACTOR + 1.0);
            if (randomSample < p) {
                counter++;
            }
        }
        this.lru = packLruAndLfu(nowMillis, counter, lfuMinutes(nowMillis));
    }

    void inheritAndTouch(RedisObject previous, long nowMillis) {
        if (previous != null) {
            this.lru = previous.lru;
        }
        touch(nowMillis);
    }

    static int lfuMinutes(long nowMillis) {
        return (int) (Math.max(0L, nowMillis / 60_000L) & 0xFFFFL);
    }

    static int lfuElapsedMinutes(int nowMinutes, int ldtMinutes) {
        return nowMinutes >= ldtMinutes ? (nowMinutes - ldtMinutes) : (65536 - ldtMinutes + nowMinutes);
    }

    private static long packLruAndLfu(long nowMillis, int counter, int ldtMinutes) {
        return (nowMillis & LRU_MILLIS_MASK)
                | ((counter & 0xFFL) << LFU_COUNTER_SHIFT)
                | ((ldtMinutes & 0xFFFFL) << LFU_LDT_SHIFT);
    }

    static final class StringObj extends RedisObject {
        private final Bytes value;

        private StringObj(Bytes value, long nowMillis) {
            super(nowMillis);
            this.value = Objects.requireNonNull(value, "value");
        }

        @Override
        Type type() {
            return Type.STRING;
        }

        Bytes value() {
            return value;
        }
    }

    static final class ListObj extends RedisObject {
        private final ArrayDeque<Bytes> deque = new ArrayDeque<>();

        private ListObj(long nowMillis) {
            super(nowMillis);
        }

        @Override
        Type type() {
            return Type.LIST;
        }

        ArrayDeque<Bytes> deque() {
            return deque;
        }
    }

    static final class HashObj extends RedisObject {
        private final Dict<Bytes, Bytes> map = new Dict<>();

        private HashObj(long nowMillis) {
            super(nowMillis);
        }

        @Override
        Type type() {
            return Type.HASH;
        }

        Dict<Bytes, Bytes> map() {
            return map;
        }
    }

    static final class SetObj extends RedisObject {
        private final Dict<Bytes, Boolean> members = new Dict<>();

        private SetObj(long nowMillis) {
            super(nowMillis);
        }

        @Override
        Type type() {
            return Type.SET;
        }

        Dict<Bytes, Boolean> members() {
            return members;
        }
    }

    static final class ZSetObj extends RedisObject {
        private final Dict<Bytes, Double> scores = new Dict<>();
        private final SkipList skipList = new SkipList();

        private ZSetObj(long nowMillis) {
            super(nowMillis);
        }

        @Override
        Type type() {
            return Type.ZSET;
        }

        Dict<Bytes, Double> scores() {
            return scores;
        }

        SkipList skipList() {
            return skipList;
        }
    }

    static final class BloomObj extends RedisObject {
        private final BloomFilter filter;

        private BloomObj(BloomFilter filter, long nowMillis) {
            super(nowMillis);
            this.filter = Objects.requireNonNull(filter, "filter");
        }

        @Override
        Type type() {
            return Type.BLOOM;
        }

        BloomFilter filter() {
            return filter;
        }
    }

    static final class StreamObj extends RedisObject {
        private final TreeMap<StreamId, List<Bytes>> entries = new TreeMap<>();
        private StreamId lastId = StreamId.ZERO;

        private StreamObj(long nowMillis) {
            super(nowMillis);
        }

        @Override
        Type type() {
            return Type.STREAM;
        }

        TreeMap<StreamId, List<Bytes>> entries() {
            return entries;
        }

        StreamId lastId() {
            return lastId;
        }

        void setLastId(StreamId lastId) {
            this.lastId = Objects.requireNonNull(lastId, "lastId");
        }
    }
}
