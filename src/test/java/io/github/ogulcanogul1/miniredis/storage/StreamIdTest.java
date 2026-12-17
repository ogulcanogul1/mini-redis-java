package io.github.ogulcanogul1.miniredis.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.util.Clock;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StreamIdTest {

    @Test
    void parsesStrictIdsAndRejectsMalformedInputs() {
        assertThat(StreamId.parse(Bytes.ascii("0-0"))).contains(StreamId.ZERO);
        assertThat(StreamId.parse(Bytes.ascii("1700000000000-42"))).contains(new StreamId(1700000000000L, 42L));

        assertThat(StreamId.parse(Bytes.ascii(""))).isEmpty();
        assertThat(StreamId.parse(Bytes.ascii("123"))).isEmpty();
        assertThat(StreamId.parse(Bytes.ascii("-1"))).isEmpty();
        assertThat(StreamId.parse(Bytes.ascii("1-"))).isEmpty();
        assertThat(StreamId.parse(Bytes.ascii("1--2"))).isEmpty();
        assertThat(StreamId.parse(Bytes.ascii("01-0"))).isEmpty();
        assertThat(StreamId.parse(Bytes.ascii("1-abc"))).isEmpty();
        assertThat(StreamId.parse(Bytes.ascii("*"))).isEmpty();
    }

    @Test
    void parsesRangeBoundsIncludingSentinelsAndTimestampOnly() {
        assertThat(StreamId.parseRangeBound(Bytes.ascii("-"), true)).contains(StreamId.MIN);
        assertThat(StreamId.parseRangeBound(Bytes.ascii("+"), false)).contains(StreamId.MAX);
        assertThat(StreamId.parseRangeBound(Bytes.ascii("100"), true)).contains(new StreamId(100L, 0L));
        assertThat(StreamId.parseRangeBound(Bytes.ascii("100"), false)).contains(new StreamId(100L, Long.MAX_VALUE));
        assertThat(StreamId.parseRangeBound(Bytes.ascii("100-5"), true)).contains(new StreamId(100L, 5L));
        assertThat(StreamId.parseRangeBound(Bytes.ascii("bad"), true)).isEmpty();
    }

    @Test
    void validatesNonNegativeComponentsAndOrdersLexicographically() {
        assertThatThrownBy(() -> new StreamId(-1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StreamId(0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StreamEntry(StreamId.ZERO, List.of(Bytes.ascii("onlyKey"))))
                .isInstanceOf(IllegalArgumentException.class);

        StreamId a = new StreamId(10, 0);
        StreamId b = new StreamId(10, 1);
        StreamId c = new StreamId(11, 0);
        assertThat(a).isLessThan(b);
        assertThat(b).isLessThan(c);
        assertThat(a.toString()).isEqualTo("10-0");
        assertThat(a.toBytes()).isEqualTo(Bytes.ascii("10-0"));
    }

    @Test
    void dictAndHashMapKeyspacesSupportStreamsAndMemoryEstimate() {
        Clock fixed = new Clock() {
            @Override
            public long millis() {
                return 42L;
            }

            @Override
            public long nanoTime() {
                return 0L;
            }
        };
        for (Keyspace ks : List.of(new DictKeyspace(fixed), new HashMapKeyspace(fixed))) {
            Bytes key = Bytes.ascii("st");
            assertThat(ks.streamAdd(key, null, List.of(Bytes.ascii("k"), Bytes.ascii("v"))))
                    .isEqualTo(KeyspaceResult.ok(Optional.of(new StreamId(42L, 0L))));
            assertThat(ks.streamAdd(key, null, List.of(Bytes.ascii("k2"), Bytes.ascii("v2"))))
                    .isEqualTo(KeyspaceResult.ok(Optional.of(new StreamId(42L, 1L))));
            assertThat(ks.streamAdd(key, new StreamId(42L, 1L), List.of(Bytes.ascii("k3"), Bytes.ascii("v3"))))
                    .isEqualTo(KeyspaceResult.ok(Optional.empty()));
            assertThat(ks.streamLen(key)).isEqualTo(KeyspaceResult.ok(2));
            KeyspaceResult<List<StreamEntry>> range = ks.streamRange(key, StreamId.MIN, StreamId.MAX, 1);
            assertThat(range).isInstanceOf(KeyspaceResult.Ok.class);
            if (range instanceof KeyspaceResult.Ok(var entries)) {
                assertThat(entries).hasSize(1);
            }
            assertThat(ks.usedMemoryBytes()).isGreaterThan(0L);
        }
    }
}
