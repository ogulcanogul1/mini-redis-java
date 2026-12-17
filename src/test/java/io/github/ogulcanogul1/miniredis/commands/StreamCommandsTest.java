package io.github.ogulcanogul1.miniredis.commands;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.persistence.RdbCodec;
import io.github.ogulcanogul1.miniredis.storage.Keyspace;
import io.github.ogulcanogul1.miniredis.storage.Keyspaces;
import io.github.ogulcanogul1.miniredis.util.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class StreamCommandsTest {

    @Test
    void autoGeneratesMonotonicIdsEvenWhenClockStallsOrMovesBackward() {
        AtomicLong now = new AtomicLong(1_000L);
        Clock clock = new Clock() {
            @Override
            public long millis() {
                return now.get();
            }

            @Override
            public long nanoTime() {
                return now.get() * 1_000_000L;
            }
        };
        Keyspace ks = Keyspaces.inMemory(clock);
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));

        assertThat(d.dispatch(argv("XADD", "s", "*", "a", "1"))).isEqualTo(Reply.bulk(Bytes.ascii("1000-0")));
        assertThat(d.dispatch(argv("XADD", "s", "*", "b", "2"))).isEqualTo(Reply.bulk(Bytes.ascii("1000-1")));

        // Clock moves backward: top millis must be preserved and sequence incremented.
        now.set(500L);
        assertThat(d.dispatch(argv("XADD", "s", "*", "c", "3"))).isEqualTo(Reply.bulk(Bytes.ascii("1000-2")));

        // Clock advances: sequence resets to 0.
        now.set(2_000L);
        assertThat(d.dispatch(argv("XADD", "s", "*", "d", "4"))).isEqualTo(Reply.bulk(Bytes.ascii("2000-0")));

        assertThat(d.dispatch(argv("XLEN", "s"))).isEqualTo(Reply.integer(4));
        assertThat(d.dispatch(argv("XLEN", "missing"))).isEqualTo(Reply.integer(0));
    }

    @Test
    void xrangeSupportsSentinelsSubrangesTimestampBoundsAndCount() {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));

        d.dispatch(argv("XADD", "events", "100-0", "k", "v0"));
        d.dispatch(argv("XADD", "events", "100-1", "k", "v1"));
        d.dispatch(argv("XADD", "events", "200-0", "k", "v2"));

        Reply.ArrayReply all = (Reply.ArrayReply) d.dispatch(argv("XRANGE", "events", "-", "+"));
        assertThat(all.elements())
                .containsExactly(
                        entryReply("100-0", "k", "v0"), entryReply("100-1", "k", "v1"), entryReply("200-0", "k", "v2"));

        Reply.ArrayReply byTs = (Reply.ArrayReply) d.dispatch(argv("XRANGE", "events", "100", "100"));
        assertThat(byTs.elements()).containsExactly(entryReply("100-0", "k", "v0"), entryReply("100-1", "k", "v1"));

        Reply.ArrayReply limited = (Reply.ArrayReply) d.dispatch(argv("XRANGE", "events", "-", "+", "COUNT", "2"));
        assertThat(limited.elements()).containsExactly(entryReply("100-0", "k", "v0"), entryReply("100-1", "k", "v1"));

        assertThat(d.dispatch(argv("XRANGE", "events", "200-0", "100-0"))).isEqualTo(Reply.array(List.of()));
        assertThat(d.dispatch(argv("XRANGE", "missing", "-", "+"))).isEqualTo(Reply.array(List.of()));
    }

    @Test
    void rejectsZeroNonMonotonicMalformedWrongTypeAndOddArity() {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));

        assertThat(d.dispatch(argv("XADD", "s", "0-0", "f", "v")))
                .isEqualTo(Reply.error("ERR The ID specified in XADD must be greater than 0-0"));
        assertThat(d.dispatch(argv("XADD", "s", "bad", "f", "v")))
                .isEqualTo(Reply.error("ERR Invalid stream ID specified as stream command argument"));
        assertThat(d.dispatch(argv("XADD", "s", "*", "onlyField")))
                .isEqualTo(Reply.error("ERR wrong number of arguments for 'xadd' command"));
        assertThat(ks.exists(Bytes.ascii("s"))).isFalse();

        assertThat(d.dispatch(argv("XADD", "s", "10-5", "f", "1"))).isEqualTo(Reply.bulk(Bytes.ascii("10-5")));
        assertThat(d.dispatch(argv("XADD", "s", "10-5", "f", "2")))
                .isEqualTo(Reply.error(
                        "ERR The ID specified in XADD is equal or smaller than the target stream top item"));
        assertThat(d.dispatch(argv("XADD", "s", "9-99", "f", "2")))
                .isEqualTo(Reply.error(
                        "ERR The ID specified in XADD is equal or smaller than the target stream top item"));
        assertThat(d.dispatch(argv("XLEN", "s"))).isEqualTo(Reply.integer(1));

        ks.set(Bytes.ascii("str"), Bytes.ascii("val"));
        assertThat(d.dispatch(argv("XADD", "str", "*", "f", "v"))).isEqualTo(Errors.WRONGTYPE);
        assertThat(d.dispatch(argv("XLEN", "str"))).isEqualTo(Errors.WRONGTYPE);
        assertThat(d.dispatch(argv("XRANGE", "str", "-", "+"))).isEqualTo(Errors.WRONGTYPE);
        assertThat(d.dispatch(argv("XRANGE", "s", "bad", "+")))
                .isEqualTo(Reply.error("ERR Invalid stream ID specified as stream command argument"));
        assertThat(d.dispatch(argv("XRANGE", "s", "-", "+", "COUNT", "-1"))).isEqualTo(Errors.NOT_INTEGER);
        assertThat(d.dispatch(argv("XRANGE", "s", "-", "+", "BAD", "1"))).isEqualTo(Errors.SYNTAX);
    }

    @Test
    void rdbSnapshotRoundTripPreservesEntriesAndLastId() {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));
        d.dispatch(argv("XADD", "orders", "50-2", "item", "book", "qty", "3"));

        byte[] encoded = RdbCodec.encode(ks.snapshotEntries());
        Keyspace restored = Keyspaces.inMemory();
        restored.restoreSnapshot(RdbCodec.decode(encoded));
        Dispatcher d2 = new Dispatcher(CommandTable.standard(), new CommandContext(restored));

        assertThat(d2.dispatch(argv("XLEN", "orders"))).isEqualTo(Reply.integer(1));
        assertThat(d2.dispatch(argv("XRANGE", "orders", "-", "+")))
                .isEqualTo(Reply.array(List.of(entryReply("50-2", "item", "book", "qty", "3"))));
        assertThat(d2.dispatch(argv("XADD", "orders", "50-2", "item", "pen")))
                .isEqualTo(Reply.error(
                        "ERR The ID specified in XADD is equal or smaller than the target stream top item"));
    }

    private static List<Bytes> argv(String... parts) {
        return List.of(parts).stream().map(Bytes::ascii).toList();
    }

    private static Reply entryReply(String id, String... fieldsAndValues) {
        return Reply.array(List.of(
                Reply.bulk(Bytes.ascii(id)),
                Reply.array(List.of(fieldsAndValues).stream()
                        .map(s -> Reply.bulk(Bytes.ascii(s)))
                        .toList())));
    }
}
