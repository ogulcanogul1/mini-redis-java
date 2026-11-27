package io.github.ogulcanogul1.miniredis.commands;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.storage.Keyspace;
import io.github.ogulcanogul1.miniredis.storage.Keyspaces;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class BlockingListCommandsTest {

    @Test
    void immediateBlpopAndBrpopReturnFirstNonEmptyListElement() {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));

        d.dispatch(List.of(Bytes.ascii("RPUSH"), Bytes.ascii("q2"), Bytes.ascii("a"), Bytes.ascii("b")));

        assertThat(d.dispatch(List.of(Bytes.ascii("BLPOP"), Bytes.ascii("q1"), Bytes.ascii("q2"), Bytes.ascii("1"))))
                .isEqualTo(Reply.array(List.of(Reply.bulk(Bytes.ascii("q2")), Reply.bulk(Bytes.ascii("a")))));
        assertThat(d.dispatch(List.of(Bytes.ascii("BRPOP"), Bytes.ascii("q1"), Bytes.ascii("q2"), Bytes.ascii("1"))))
                .isEqualTo(Reply.array(List.of(Reply.bulk(Bytes.ascii("q2")), Reply.bulk(Bytes.ascii("b")))));
    }

    @Test
    void blockedWaiterWakesOnLpushInFifoOrderAndTimesOutWithNullArray() throws Exception {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));

        BlockingQueue<Reply> async1 = new LinkedBlockingQueue<>();
        BlockingQueue<Reply> async2 = new LinkedBlockingQueue<>();
        SessionAuthState s1 = d.newSessionState(true, async1::add);
        SessionAuthState s2 = d.newSessionState(true, async2::add);

        assertThat(d.dispatch(List.of(Bytes.ascii("BLPOP"), Bytes.ascii("jobs"), Bytes.ascii("5")), s1))
                .isEqualTo(Reply.NO_REPLY);
        assertThat(d.dispatch(List.of(Bytes.ascii("BRPOP"), Bytes.ascii("jobs"), Bytes.ascii("0.05")), s2))
                .isEqualTo(Reply.NO_REPLY);

        // Push 1 element: first waiter (s1) wakes up immediately; second waiter (s2) times out.
        assertThat(d.dispatch(List.of(Bytes.ascii("RPUSH"), Bytes.ascii("jobs"), Bytes.ascii("task-1"))))
                .isEqualTo(Reply.integer(1));

        assertThat(async1.poll(1, TimeUnit.SECONDS))
                .isEqualTo(Reply.array(List.of(Reply.bulk(Bytes.ascii("jobs")), Reply.bulk(Bytes.ascii("task-1")))));
        assertThat(async2.poll(1, TimeUnit.SECONDS)).isEqualTo(Reply.NULL_ARRAY);
    }

    @Test
    void rejectsNegativeOrInvalidTimeoutAndWrongType() {
        Keyspace ks = Keyspaces.inMemory();
        Dispatcher d = new Dispatcher(CommandTable.standard(), new CommandContext(ks));
        ks.set(Bytes.ascii("str"), Bytes.ascii("v"));

        assertThat(d.dispatch(List.of(Bytes.ascii("BLPOP"), Bytes.ascii("str"), Bytes.ascii("1"))))
                .isEqualTo(Errors.WRONGTYPE);
        assertThat(d.dispatch(List.of(Bytes.ascii("BLPOP"), Bytes.ascii("k"), Bytes.ascii("-1"))))
                .isEqualTo(Reply.error("ERR timeout is not a float or out of range"));
        assertThat(d.dispatch(List.of(Bytes.ascii("BRPOP"), Bytes.ascii("k"), Bytes.ascii("abc"))))
                .isEqualTo(Reply.error("ERR timeout is not a float or out of range"));
    }
}
