package io.github.ogulcanogul1.miniredis.commands;

import io.github.ogulcanogul1.miniredis.concurrency.NamedThreadFactory;
import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.storage.Keyspace;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates non-blocking {@code BLPOP}/{@code BRPOP} waiters across client sessions so reactor
 * event-loop threads never block waiting for list elements (Faz 11.4).
 */
final class BlockingListBroker {

    private static final ScheduledExecutorService TIMER =
            Executors.newSingleThreadScheduledExecutor(new NamedThreadFactory("blpop-timer", true, (t, e) -> {}));

    private final Deque<Waiter> waiters = new ArrayDeque<>();
    private volatile int activeWaiterCount;

    Reply handleBlockingPop(Keyspace keyspace, SessionAuthState session, List<Bytes> argv, boolean left) {
        Optional<Double> timeoutOpt = ListCommands.parseTimeoutSeconds(argv.getLast());
        if (timeoutOpt.isEmpty()) {
            return ListCommands.INVALID_TIMEOUT;
        }
        double timeoutSeconds = timeoutOpt.get();
        List<Bytes> keys = List.copyOf(argv.subList(1, argv.size() - 1));

        synchronized (this) {
            Reply immediate = ListCommands.tryImmediateBlockingPop(keyspace, keys, left);
            if (immediate != null) {
                return immediate;
            }
            if (session == SessionAuthState.unrestricted()) {
                return Reply.NULL_ARRAY;
            }
            Waiter waiter = new Waiter(session, keys, left);
            waiters.addLast(waiter);
            activeWaiterCount = waiters.size();
            if (timeoutSeconds > 0.0) {
                long delayMillis = Math.max(1L, Math.round(timeoutSeconds * 1000.0));
                ScheduledFuture<?> future = TIMER.schedule(() -> onTimeout(waiter), delayMillis, TimeUnit.MILLISECONDS);
                waiter.setTimeoutFuture(future);
            }
            return Reply.NO_REPLY;
        }
    }

    void onAfterWrite(Keyspace keyspace) {
        if (activeWaiterCount == 0) {
            return;
        }
        synchronized (this) {
            Iterator<Waiter> it = waiters.iterator();
            while (it.hasNext()) {
                Waiter waiter = it.next();
                if (waiter.isDone()) {
                    it.remove();
                    continue;
                }
                Reply popped = ListCommands.tryImmediateBlockingPop(keyspace, waiter.keys, waiter.left);
                if (popped != null) {
                    it.remove();
                    if (waiter.complete()) {
                        waiter.session.pushAsync(popped);
                    }
                }
            }
            activeWaiterCount = waiters.size();
        }
    }

    synchronized void removeSession(SessionAuthState session) {
        if (activeWaiterCount == 0) {
            return;
        }
        Iterator<Waiter> it = waiters.iterator();
        while (it.hasNext()) {
            Waiter waiter = it.next();
            if (waiter.session == session) {
                waiter.complete();
                it.remove();
            }
        }
        activeWaiterCount = waiters.size();
    }

    private void onTimeout(Waiter waiter) {
        boolean sendTimeout = false;
        synchronized (this) {
            if (waiter.complete()) {
                waiters.remove(waiter);
                activeWaiterCount = waiters.size();
                sendTimeout = true;
            }
        }
        if (sendTimeout) {
            waiter.session.pushAsync(Reply.NULL_ARRAY);
        }
    }

    private static final class Waiter {
        private final SessionAuthState session;
        private final List<Bytes> keys;
        private final boolean left;
        private final AtomicBoolean done = new AtomicBoolean(false);
        private volatile ScheduledFuture<?> timeoutFuture;

        Waiter(SessionAuthState session, List<Bytes> keys, boolean left) {
            this.session = session;
            this.keys = keys;
            this.left = left;
        }

        void setTimeoutFuture(ScheduledFuture<?> timeoutFuture) {
            this.timeoutFuture = timeoutFuture;
        }

        boolean isDone() {
            return done.get();
        }

        boolean complete() {
            if (!done.compareAndSet(false, true)) {
                return false;
            }
            ScheduledFuture<?> f = timeoutFuture;
            if (f != null) {
                f.cancel(false);
            }
            return true;
        }
    }
}
