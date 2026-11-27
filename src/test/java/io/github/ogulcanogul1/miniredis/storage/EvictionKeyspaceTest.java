package io.github.ogulcanogul1.miniredis.storage;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.util.Clock;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class EvictionKeyspaceTest {

    @Test
    void allkeysLruEvictsLeastRecentlyUsedEntries() {
        AtomicLong millis = new AtomicLong(1_000L);
        Clock clock = fakeClock(millis);
        Keyspace ks = Keyspaces.sharded(1, LockType.RWLOCK, clock);
        ks.set(Bytes.ascii("old"), Bytes.ascii("value-1"));
        millis.set(2_000L);
        ks.set(Bytes.ascii("mid"), Bytes.ascii("value-2"));
        millis.set(3_000L);
        ks.set(Bytes.ascii("new"), Bytes.ascii("value-3"));

        // Touch "old" so "mid" becomes the least recently used.
        millis.set(4_000L);
        assertThat(ks.get(Bytes.ascii("old"))).isPresent();

        long twoEntriesBudget = ks.usedMemoryBytes() - 1;
        int evicted = ks.evictIfNeeded(twoEntriesBudget, EvictionPolicy.ALLKEYS_LRU, 5);
        assertThat(evicted).isGreaterThanOrEqualTo(1);
        assertThat(ks.exists(Bytes.ascii("mid"))).isFalse();
        assertThat(ks.exists(Bytes.ascii("old"))).isTrue();
    }

    @Test
    void volatileLruOnlyEvictsKeysWithTtl() {
        Keyspace ks = Keyspaces.sharded(1, LockType.RWLOCK);
        ks.set(Bytes.ascii("perm"), Bytes.ascii("keep"));
        ks.set(Bytes.ascii("temp"), Bytes.ascii("drop"), SetCondition.ALWAYS, 60_000L);

        long oneEntryBudget = ks.usedMemoryBytes() - 1;
        int evicted = ks.evictIfNeeded(oneEntryBudget, EvictionPolicy.VOLATILE_LRU, 5);
        assertThat(evicted).isEqualTo(1);
        assertThat(ks.exists(Bytes.ascii("perm"))).isTrue();
        assertThat(ks.exists(Bytes.ascii("temp"))).isFalse();
    }

    @Test
    void allkeysLfuEvictsLeastFrequentlyUsedEvenWhenMoreRecent() {
        AtomicLong millis = new AtomicLong(1_000L);
        Keyspace ks = Keyspaces.sharded(1, LockType.RWLOCK, fakeClock(millis));
        ks.set(Bytes.ascii("hot"), Bytes.ascii("value-1"));
        ks.set(Bytes.ascii("warm"), Bytes.ascii("value-2"));

        // Touch "hot" and "warm" at t=1_000..2_000 so both have LFU counter >= 6.
        for (int i = 0; i < 30; i++) {
            assertThat(ks.get(Bytes.ascii("hot"))).isPresent();
        }
        assertThat(ks.get(Bytes.ascii("warm"))).isPresent();

        // Insert "cold" later at t=5_000 without reading it (newest LRU, but LFU counter = 5).
        millis.set(5_000L);
        ks.set(Bytes.ascii("cold"), Bytes.ascii("value-3"));

        long twoEntriesBudget = ks.usedMemoryBytes() - 1;
        int evicted = ks.evictIfNeeded(twoEntriesBudget, EvictionPolicy.ALLKEYS_LFU, 5);
        assertThat(evicted).isEqualTo(1);
        assertThat(ks.exists(Bytes.ascii("cold"))).isFalse();
        assertThat(ks.exists(Bytes.ascii("hot"))).isTrue();
        assertThat(ks.exists(Bytes.ascii("warm"))).isTrue();
    }

    @Test
    void allkeysLfuDecaysStaleHotKeyAndVolatileLfuProtectsPermanentKeys() {
        AtomicLong millis = new AtomicLong(60_000L);
        Keyspace ks = Keyspaces.sharded(1, LockType.RWLOCK, fakeClock(millis));
        ks.set(Bytes.ascii("staleHot"), Bytes.ascii("value-1"), SetCondition.ALWAYS, 3_600_000L);
        for (int i = 0; i < 40; i++) {
            assertThat(ks.get(Bytes.ascii("staleHot"))).isPresent();
        }

        // Advance 25 minutes: "staleHot" counter decays to 0.
        millis.set(60_000L + 25L * 60_000L);
        ks.set(Bytes.ascii("freshTtl"), Bytes.ascii("value-2"), SetCondition.ALWAYS, 3_600_000L);
        assertThat(ks.get(Bytes.ascii("freshTtl"))).isPresent();
        ks.set(Bytes.ascii("permanent"), Bytes.ascii("value-3"));

        long twoEntriesBudget = ks.usedMemoryBytes() - 1;
        int evicted = ks.evictIfNeeded(twoEntriesBudget, EvictionPolicy.VOLATILE_LFU, 5);
        assertThat(evicted).isEqualTo(1);
        assertThat(ks.exists(Bytes.ascii("staleHot"))).isFalse();
        assertThat(ks.exists(Bytes.ascii("freshTtl"))).isTrue();
        assertThat(ks.exists(Bytes.ascii("permanent"))).isTrue();
    }

    private static Clock fakeClock(AtomicLong millis) {
        return new Clock() {
            @Override
            public long millis() {
                return millis.get();
            }

            @Override
            public long nanoTime() {
                return millis.get() * 1_000_000L;
            }
        };
    }
}
