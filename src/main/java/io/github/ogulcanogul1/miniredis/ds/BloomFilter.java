package io.github.ogulcanogul1.miniredis.ds;

import java.util.Objects;

/**
 * Probabilistic space-efficient set membership data structure using optimal bit array sizing
 * {@code m = ceil(-n * ln(p) / (ln(2)^2))}, {@code k = round((m / n) * ln(2))} hash functions, and
 * Kirsch-Mitzenmacher double hashing over two deterministic 128-bit SipHash-2-4 seeds (Faz 11.3).
 */
public final class BloomFilter {

    /** Default false-positive rate used when {@code BF.ADD} auto-creates a filter. */
    public static final double DEFAULT_ERROR_RATE = 0.01;

    /** Default expected capacity used when {@code BF.ADD} auto-creates a filter. */
    public static final long DEFAULT_CAPACITY = 100L;

    /** Hard cap on bit array size (64 Mbit = 8 MiB) to prevent unbounded allocation. */
    public static final int MAX_BITS = 64 * 1_048_576;

    private static final double LN2 = Math.log(2.0);
    private static final double LN2_SQUARED = LN2 * LN2;

    // Deterministic seeds so RDB snapshot persistence preserves exact bit positions across restarts.
    private static final SipHasher HASH_1 = new SipHasher(0x0706050403020100L, 0x0f0e0d0c0b0a0908L);
    private static final SipHasher HASH_2 = new SipHasher(0x1716151413121110L, 0x1f1e1d1c1b1a1918L);

    private final int bitSize;
    private final int hashFunctions;
    private final long[] words;

    /**
     * Constructs a Bloom filter from raw parameters and word array (makes a defensive copy of
     * {@code words}).
     */
    public BloomFilter(int bitSize, int hashFunctions, long[] words) {
        if (bitSize <= 0 || (bitSize & 63) != 0 || bitSize > MAX_BITS) {
            throw new IllegalArgumentException(
                    "bitSize must be a positive multiple of 64 up to " + MAX_BITS + ", got " + bitSize);
        }
        if (hashFunctions < 1 || hashFunctions > 64) {
            throw new IllegalArgumentException("hashFunctions must be in [1, 64], got " + hashFunctions);
        }
        Objects.requireNonNull(words, "words");
        if (words.length != bitSize / 64) {
            throw new IllegalArgumentException(
                    "words.length (" + words.length + ") does not match bitSize / 64 (" + (bitSize / 64) + ")");
        }
        this.bitSize = bitSize;
        this.hashFunctions = hashFunctions;
        this.words = words.clone();
    }

    /** Creates an optimally sized empty Bloom filter for {@code errorRate} and {@code capacity}. */
    public static BloomFilter create(double errorRate, long capacity) {
        if (!(errorRate > 0.0 && errorRate < 1.0) || Double.isNaN(errorRate)) {
            throw new IllegalArgumentException("errorRate must be in (0, 1), got " + errorRate);
        }
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1, got " + capacity);
        }
        double rawBits = Math.ceil(-(double) capacity * Math.log(errorRate) / LN2_SQUARED);
        long alignedBits = Math.max(64L, Math.min(MAX_BITS, ((long) rawBits + 63L) & ~63L));
        int bitSize = (int) alignedBits;
        int k = Math.max(1, Math.min(32, (int) Math.round(((double) bitSize / (double) capacity) * LN2)));
        return new BloomFilter(bitSize, k, new long[bitSize / 64]);
    }

    /**
     * Adds {@code item} to the filter.
     *
     * @return {@code true} if at least one bit was newly set, {@code false} if all bits were
     *     already set
     */
    public boolean add(Bytes item) {
        Objects.requireNonNull(item, "item");
        byte[] raw = item.toByteArray();
        long h1 = HASH_1.sipHash24(raw);
        long h2 = HASH_2.sipHash24(raw);
        boolean changed = false;
        for (int i = 0; i < hashFunctions; i++) {
            int bit = bitIndex(h1, h2, i, bitSize);
            int wordIdx = bit >>> 6;
            long mask = 1L << (bit & 63);
            if ((words[wordIdx] & mask) == 0L) {
                words[wordIdx] |= mask;
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Tests whether {@code item} may be in the filter ({@code false} means definitely not present;
     * {@code true} means probably present within configured false-positive rate).
     */
    public boolean mightContain(Bytes item) {
        Objects.requireNonNull(item, "item");
        byte[] raw = item.toByteArray();
        long h1 = HASH_1.sipHash24(raw);
        long h2 = HASH_2.sipHash24(raw);
        for (int i = 0; i < hashFunctions; i++) {
            int bit = bitIndex(h1, h2, i, bitSize);
            if ((words[bit >>> 6] & (1L << (bit & 63))) == 0L) {
                return false;
            }
        }
        return true;
    }

    public int bitSize() {
        return bitSize;
    }

    public int hashFunctions() {
        return hashFunctions;
    }

    public int wordCount() {
        return words.length;
    }

    /** Returns a defensive copy of the underlying 64-bit word array. */
    public long[] toWordArray() {
        return words.clone();
    }

    private static int bitIndex(long h1, long h2, int i, int bitSize) {
        return (int) Long.remainderUnsigned(h1 + (long) i * h2, bitSize);
    }
}
