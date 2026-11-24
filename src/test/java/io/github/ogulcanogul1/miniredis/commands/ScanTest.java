package io.github.ogulcanogul1.miniredis.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.storage.Keyspace;
import io.github.ogulcanogul1.miniredis.storage.Keyspaces;
import io.github.ogulcanogul1.miniredis.storage.LockType;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ScanTest {

    @Test
    void scanIteratesAllMatchingKeysIncrementallyAcrossShards() {
        Keyspace ks = Keyspaces.sharded(8, LockType.RWLOCK);
        for (int i = 0; i < 40; i++) {
            ks.set(Bytes.utf8("user:" + i), Bytes.utf8("v" + i));
            ks.set(Bytes.utf8("order:" + i), Bytes.utf8("o" + i));
        }
        Dispatcher dispatcher = new Dispatcher(CommandTable.standard(), new CommandContext(ks));

        Set<String> seen = new HashSet<>();
        String cursor = "0";
        int iterations = 0;
        do {
            Reply reply = dispatcher.dispatch(List.of(
                    Bytes.utf8("SCAN"),
                    Bytes.utf8(cursor),
                    Bytes.utf8("MATCH"),
                    Bytes.utf8("user:*"),
                    Bytes.utf8("COUNT"),
                    Bytes.utf8("5")));
            assertTrue(reply instanceof Reply.ArrayReply);
            Reply.ArrayReply outer = (Reply.ArrayReply) reply;
            cursor = ((Reply.BulkString) outer.elements().get(0)).value().decode(StandardCharsets.UTF_8);
            Reply.ArrayReply keys = (Reply.ArrayReply) outer.elements().get(1);
            for (Reply k : keys.elements()) {
                seen.add(((Reply.BulkString) k).value().decode(StandardCharsets.UTF_8));
            }
            iterations++;
        } while (!"0".equals(cursor) && iterations < 200);

        assertEquals("0", cursor);
        assertEquals(40, seen.size());
        assertTrue(iterations > 1, "scan should take multiple incremental steps");
    }

    @Test
    void scanRejectsInvalidSyntaxAndNegativeCursor() {
        Dispatcher dispatcher = new Dispatcher(CommandTable.standard(), new CommandContext(Keyspaces.inMemory()));
        assertTrue(dispatcher.dispatch(List.of(Bytes.utf8("SCAN"), Bytes.utf8("-1"))) instanceof Reply.ErrorReply);
        assertTrue(
                dispatcher.dispatch(List.of(Bytes.utf8("SCAN"), Bytes.utf8("0"), Bytes.utf8("BOGUS")))
                        instanceof Reply.ErrorReply);
        assertTrue(
                dispatcher.dispatch(List.of(Bytes.utf8("SCAN"), Bytes.utf8("0"), Bytes.utf8("COUNT"), Bytes.utf8("0")))
                        instanceof Reply.ErrorReply);
    }
}
