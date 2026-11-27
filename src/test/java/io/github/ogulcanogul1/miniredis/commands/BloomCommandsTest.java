package io.github.ogulcanogul1.miniredis.commands;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.persistence.RdbCodec;
import io.github.ogulcanogul1.miniredis.storage.Keyspace;
import io.github.ogulcanogul1.miniredis.storage.Keyspaces;
import java.util.List;
import org.junit.jupiter.api.Test;

class BloomCommandsTest {

    @Test
    void bfReserveAddExistsAndRdbRoundTrip() {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));

        assertThat(d.dispatch(List.of(
                        Bytes.ascii("BF.RESERVE"), Bytes.ascii("users"), Bytes.ascii("0.01"), Bytes.ascii("200"))))
                .isEqualTo(Reply.OK);
        // Duplicate BF.RESERVE returns ERR item exists.
        assertThat(d.dispatch(List.of(
                        Bytes.ascii("BF.RESERVE"), Bytes.ascii("users"), Bytes.ascii("0.01"), Bytes.ascii("200"))))
                .isEqualTo(Reply.error("ERR item exists"));

        assertThat(d.dispatch(List.of(Bytes.ascii("BF.ADD"), Bytes.ascii("users"), Bytes.ascii("alice"))))
                .isEqualTo(Reply.integer(1));
        assertThat(d.dispatch(List.of(Bytes.ascii("BF.ADD"), Bytes.ascii("users"), Bytes.ascii("alice"))))
                .isEqualTo(Reply.integer(0));
        assertThat(d.dispatch(List.of(Bytes.ascii("BF.EXISTS"), Bytes.ascii("users"), Bytes.ascii("alice"))))
                .isEqualTo(Reply.integer(1));
        assertThat(d.dispatch(List.of(Bytes.ascii("BF.EXISTS"), Bytes.ascii("users"), Bytes.ascii("bob"))))
                .isEqualTo(Reply.integer(0));

        // Auto-create via BF.ADD on missing key.
        assertThat(d.dispatch(List.of(Bytes.ascii("BF.ADD"), Bytes.ascii("auto"), Bytes.ascii("v1"))))
                .isEqualTo(Reply.integer(1));
        assertThat(d.dispatch(List.of(Bytes.ascii("BF.EXISTS"), Bytes.ascii("auto"), Bytes.ascii("v1"))))
                .isEqualTo(Reply.integer(1));

        // RDB snapshot round-trip preserves Bloom filter bit array.
        byte[] rdb = RdbCodec.encode(ks.snapshotEntries());
        Keyspace restored = Keyspaces.inMemory();
        restored.restoreSnapshot(RdbCodec.decode(rdb));
        Dispatcher d2 = new Dispatcher(CommandTable.standard(), new CommandContext(restored));
        assertThat(d2.dispatch(List.of(Bytes.ascii("BF.EXISTS"), Bytes.ascii("users"), Bytes.ascii("alice"))))
                .isEqualTo(Reply.integer(1));
        assertThat(d2.dispatch(List.of(Bytes.ascii("BF.EXISTS"), Bytes.ascii("users"), Bytes.ascii("bob"))))
                .isEqualTo(Reply.integer(0));
    }

    @Test
    void wrongTypeAndInvalidArgumentsReturnExpectedErrors() {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));
        ks.set(Bytes.ascii("str"), Bytes.ascii("val"));

        assertThat(d.dispatch(List.of(Bytes.ascii("BF.ADD"), Bytes.ascii("str"), Bytes.ascii("x"))))
                .isEqualTo(Errors.WRONGTYPE);
        assertThat(d.dispatch(List.of(Bytes.ascii("BF.EXISTS"), Bytes.ascii("str"), Bytes.ascii("x"))))
                .isEqualTo(Errors.WRONGTYPE);
        assertThat(d.dispatch(
                        List.of(Bytes.ascii("BF.RESERVE"), Bytes.ascii("k"), Bytes.ascii("1.5"), Bytes.ascii("100"))))
                .isEqualTo(Reply.error("ERR (0 < error rate range < 1)"));
        assertThat(d.dispatch(
                        List.of(Bytes.ascii("BF.RESERVE"), Bytes.ascii("k"), Bytes.ascii("0.01"), Bytes.ascii("0"))))
                .isEqualTo(Reply.error("ERR (capacity should be larger than 0)"));
    }
}
