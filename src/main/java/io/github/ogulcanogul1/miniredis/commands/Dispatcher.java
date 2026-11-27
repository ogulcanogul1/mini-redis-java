package io.github.ogulcanogul1.miniredis.commands;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.storage.EvictionPolicy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the command for an argv, enforces connection authentication / protected mode, handles
 * {@code MULTI}/{@code EXEC}/{@code DISCARD}/{@code WATCH}/{@code UNWATCH}, checks arity, and runs
 * the handler. Unexpected {@link RuntimeException}s are caught here, logged at ERROR (without user
 * data), and translated to a generic error reply (K12).
 */
public final class Dispatcher {

    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);
    private static final int DEFAULT_EVICTION_SAMPLES = 5;

    private static final Reply QUEUED = new Reply.SimpleString("QUEUED");
    private static final Reply NOAUTH_ERROR = new Reply.ErrorReply("NOAUTH Authentication required.");
    private static final Reply WRONGPASS_ERROR =
            new Reply.ErrorReply("WRONGPASS invalid username-password pair or user is disabled.");
    private static final Reply NO_PASSWORD_SET_ERROR =
            new Reply.ErrorReply("ERR Client sent AUTH, but no password is set");
    private static final Reply PROTECTED_MODE_ERROR = new Reply.ErrorReply(
            "DENIED Redis is running in protected mode because protected mode is enabled and no password is set for the default user. In this mode connections are only accepted from the loopback interface.");
    private static final Reply EXEC_ABORT_ERROR =
            new Reply.ErrorReply("EXECABORT Transaction discarded because of previous errors.");
    private static final Reply READONLY_REPLICA_ERROR =
            new Reply.ErrorReply("READONLY You can't write against a read only replica.");

    private final CommandTable table;
    private final CommandContext ctx;
    private final WriteListener writeListener;
    private final long maxMemoryBytes;
    private final EvictionPolicy evictionPolicy;
    private final byte[] requirePass;
    private final boolean protectedMode;
    private final boolean replicaReadOnly;
    private final PubSubBroker pubSub = new PubSubBroker();
    private final ReplicationBroker replication = new ReplicationBroker();
    private final BlockingListBroker blockingLists = new BlockingListBroker();

    public Dispatcher(CommandTable table, CommandContext ctx) {
        this(table, ctx, (spec, argv, reply) -> {});
    }

    public Dispatcher(CommandTable table, CommandContext ctx, WriteListener writeListener) {
        this(table, ctx, writeListener, 0L, EvictionPolicy.NOEVICTION);
    }

    public Dispatcher(
            CommandTable table,
            CommandContext ctx,
            WriteListener writeListener,
            long maxMemoryBytes,
            EvictionPolicy evictionPolicy) {
        this(table, ctx, writeListener, maxMemoryBytes, evictionPolicy, null, false);
    }

    public Dispatcher(
            CommandTable table,
            CommandContext ctx,
            WriteListener writeListener,
            long maxMemoryBytes,
            EvictionPolicy evictionPolicy,
            String requirePass,
            boolean protectedMode) {
        this(table, ctx, writeListener, maxMemoryBytes, evictionPolicy, requirePass, protectedMode, false);
    }

    public Dispatcher(
            CommandTable table,
            CommandContext ctx,
            WriteListener writeListener,
            long maxMemoryBytes,
            EvictionPolicy evictionPolicy,
            String requirePass,
            boolean protectedMode,
            boolean replicaReadOnly) {
        this.table = Objects.requireNonNull(table, "table");
        this.ctx = Objects.requireNonNull(ctx, "ctx");
        this.writeListener = Objects.requireNonNull(writeListener, "writeListener");
        if (maxMemoryBytes < 0) {
            throw new IllegalArgumentException("maxMemoryBytes must be >= 0, got " + maxMemoryBytes);
        }
        this.maxMemoryBytes = maxMemoryBytes;
        this.evictionPolicy = Objects.requireNonNull(evictionPolicy, "evictionPolicy");
        this.requirePass = requirePass != null ? requirePass.getBytes(StandardCharsets.UTF_8) : null;
        this.protectedMode = protectedMode;
        this.replicaReadOnly = replicaReadOnly;
    }

    /** Creates the initial authentication/protected-mode state for a new client connection. */
    public SessionAuthState newSessionState(boolean loopback) {
        return newSessionState(loopback, reply -> {});
    }

    /** Creates the initial session state with an async push sink for Pub/Sub messages. */
    public SessionAuthState newSessionState(boolean loopback, Consumer<Reply> asyncReplySink) {
        boolean blocked = protectedMode && requirePass == null && !loopback;
        boolean authenticated = requirePass == null;
        return new SessionAuthState(authenticated, blocked, asyncReplySink);
    }

    /** Cleans up per-session resources (Pub/Sub subscriptions, replica sinks, blocked list waiters) on disconnect. */
    public void closeSession(SessionAuthState authState) {
        if (authState != null) {
            pubSub.unsubscribeAll(authState);
            replication.removeReplica(authState);
            blockingLists.removeSession(authState);
        }
    }

    /** Runs {@code argv} with an unrestricted in-process session state. */
    public Reply dispatch(List<Bytes> argv) {
        return dispatch(argv, SessionAuthState.unrestricted());
    }

    /**
     * Runs {@code argv} for a client session with {@code authState}.
     *
     * @throws IllegalArgumentException if {@code argv} is empty
     */
    public Reply dispatch(List<Bytes> argv, SessionAuthState authState) {
        Objects.requireNonNull(argv, "argv");
        Objects.requireNonNull(authState, "authState");
        if (argv.isEmpty()) {
            throw new IllegalArgumentException("argv must not be empty");
        }
        Optional<CommandSpec> found = table.lookup(argv.getFirst());
        if (found.isEmpty()) {
            if (authState.isProtectedModeBlocked()) {
                return recordError(PROTECTED_MODE_ERROR);
            }
            if (!authState.isAuthenticated()) {
                return recordError(NOAUTH_ERROR);
            }
            if (authState.isInMulti()) {
                authState.markTxDirty();
            }
            return recordError(Errors.unknownCommand(argv));
        }
        CommandSpec spec = found.get();
        String cmdName = spec.name();
        if (authState.isProtectedModeBlocked() && !"quit".equals(cmdName)) {
            return recordError(PROTECTED_MODE_ERROR);
        }
        if ("auth".equals(cmdName)) {
            ctx.stats().recordCommand();
            if (!spec.acceptsArgCount(argv.size())) {
                return recordError(Errors.wrongArity(cmdName));
            }
            if (requirePass == null) {
                return recordError(NO_PASSWORD_SET_ERROR);
            }
            if (MessageDigest.isEqual(argv.get(1).toByteArray(), requirePass)) {
                authState.markAuthenticated();
                return Reply.OK;
            }
            return recordError(WRONGPASS_ERROR);
        }
        if (!authState.isAuthenticated() && !"quit".equals(cmdName)) {
            return recordError(NOAUTH_ERROR);
        }

        if (authState.subscriptionCount() > 0
                && !"subscribe".equals(cmdName)
                && !"unsubscribe".equals(cmdName)
                && !"ping".equals(cmdName)
                && !"quit".equals(cmdName)) {
            return recordError(new Reply.ErrorReply("ERR Can't execute '"
                    + cmdName
                    + "': only (P|S)SUBSCRIBE / (P|S)UNSUBSCRIBE / PING / QUIT / RESET are allowed in this context"));
        }

        if ("publish".equals(cmdName) || "subscribe".equals(cmdName) || "unsubscribe".equals(cmdName)) {
            if (!spec.acceptsArgCount(argv.size())) {
                return recordError(Errors.wrongArity(cmdName));
            }
            ctx.stats().recordCommand();
            return switch (cmdName) {
                case "publish" -> Reply.integer(pubSub.publish(argv.get(1), argv.get(2)));
                case "subscribe" -> pubSub.subscribe(authState, argv.subList(1, argv.size()));
                case "unsubscribe" -> pubSub.unsubscribe(authState, argv.subList(1, argv.size()));
                default -> throw new IllegalStateException(cmdName);
            };
        }

        if ("replconf".equals(cmdName) || "psync".equals(cmdName) || "role".equals(cmdName)) {
            if (!spec.acceptsArgCount(argv.size())) {
                return recordError(Errors.wrongArity(cmdName));
            }
            ctx.stats().recordCommand();
            return switch (cmdName) {
                case "replconf" -> Reply.OK;
                case "psync" -> replication.handlePsync(authState, ctx);
                case "role" ->
                    Reply.array(List.of(
                            Reply.bulk(Bytes.utf8(replicaReadOnly ? "slave" : "master")),
                            Reply.integer(replication.replicaCount())));
                default -> throw new IllegalStateException(cmdName);
            };
        }

        if ("multi".equals(cmdName)
                || "exec".equals(cmdName)
                || "discard".equals(cmdName)
                || "watch".equals(cmdName)
                || "unwatch".equals(cmdName)) {
            if (!spec.acceptsArgCount(argv.size())) {
                if (authState.isInMulti()) {
                    authState.markTxDirty();
                }
                return recordError(Errors.wrongArity(cmdName));
            }
            ctx.stats().recordCommand();
            return handleTransactionCommand(cmdName, argv, authState);
        }

        if (!spec.acceptsArgCount(argv.size())) {
            if (authState.isInMulti()) {
                authState.markTxDirty();
            }
            return recordError(Errors.wrongArity(cmdName));
        }

        if (authState.isInMulti()) {
            authState.enqueue(argv);
            return QUEUED;
        }

        if ("blpop".equals(cmdName) || "brpop".equals(cmdName)) {
            if (replicaReadOnly) {
                return recordError(READONLY_REPLICA_ERROR);
            }
            ctx.stats().recordCommand();
            Reply reply = blockingLists.handleBlockingPop(ctx.keyspace(), authState, argv, "blpop".equals(cmdName));
            if (reply instanceof Reply.ErrorReply) {
                ctx.stats().recordErrorReply();
            } else if (reply != Reply.NO_REPLY && reply != Reply.NULL_ARRAY) {
                ctx.stats().recordWriteForRdb();
            }
            return reply;
        }

        ctx.stats().recordCommand();
        return executeSpec(spec, argv);
    }

    private Reply handleTransactionCommand(String cmdName, List<Bytes> argv, SessionAuthState authState) {
        return switch (cmdName) {
            case "multi" -> {
                if (authState.isInMulti()) {
                    yield recordError(new Reply.ErrorReply("ERR MULTI calls can not be nested"));
                }
                authState.beginMulti();
                yield Reply.OK;
            }
            case "discard" -> {
                if (!authState.isInMulti()) {
                    yield recordError(new Reply.ErrorReply("ERR DISCARD without MULTI"));
                }
                authState.discardTransaction();
                yield Reply.OK;
            }
            case "watch" -> {
                if (authState.isInMulti()) {
                    yield recordError(new Reply.ErrorReply("ERR WATCH inside MULTI is not allowed"));
                }
                for (int i = 1; i < argv.size(); i++) {
                    Bytes key = argv.get(i);
                    authState.watch(key, ctx.keyspace().keyVersion(key));
                }
                yield Reply.OK;
            }
            case "unwatch" -> {
                authState.unwatch();
                yield Reply.OK;
            }
            case "exec" -> executeTransaction(authState);
            default -> throw new IllegalStateException("unexpected transaction command: " + cmdName);
        };
    }

    private Reply executeTransaction(SessionAuthState authState) {
        if (!authState.isInMulti()) {
            return recordError(new Reply.ErrorReply("ERR EXEC without MULTI"));
        }
        boolean dirty = authState.isTxDirty();
        List<List<Bytes>> queued = authState.drainQueue();
        Map<Bytes, Long> watched = authState.drainWatched();
        authState.discardTransaction();
        if (dirty) {
            return recordError(EXEC_ABORT_ERROR);
        }
        for (Map.Entry<Bytes, Long> entry : watched.entrySet()) {
            if (ctx.keyspace().keyVersion(entry.getKey()) != entry.getValue()) {
                return Reply.NULL_ARRAY;
            }
        }
        List<Reply> results = new ArrayList<>(queued.size());
        for (List<Bytes> cmdArgv : queued) {
            CommandSpec spec = table.lookup(cmdArgv.getFirst()).orElseThrow();
            ctx.stats().recordCommand();
            results.add(executeSpec(spec, cmdArgv));
        }
        return Reply.array(results);
    }

    private Reply executeSpec(CommandSpec spec, List<Bytes> argv) {
        String cmdName = spec.name();
        if (replicaReadOnly && spec.flags().contains(CommandSpec.Flag.WRITE)) {
            return recordError(READONLY_REPLICA_ERROR);
        }
        if (maxMemoryBytes > 0 && spec.flags().contains(CommandSpec.Flag.WRITE) && !freesMemory(cmdName)) {
            ctx.keyspace().evictIfNeeded(maxMemoryBytes, evictionPolicy, DEFAULT_EVICTION_SAMPLES);
            if (ctx.keyspace().usedMemoryBytes() > maxMemoryBytes) {
                return recordError(Errors.OOM);
            }
        }
        try {
            Reply reply = spec.handler().execute(ctx, argv);
            if (reply instanceof Reply.ErrorReply) {
                ctx.stats().recordErrorReply();
            } else if (spec.flags().contains(CommandSpec.Flag.WRITE)) {
                ctx.stats().recordWriteForRdb();
                writeListener.onWrite(spec, argv, reply);
                replication.propagate(argv);
                blockingLists.onAfterWrite(ctx.keyspace());
                if (maxMemoryBytes > 0 && evictionPolicy != EvictionPolicy.NOEVICTION) {
                    ctx.keyspace().evictIfNeeded(maxMemoryBytes, evictionPolicy, DEFAULT_EVICTION_SAMPLES);
                }
            }
            return reply;
        } catch (RuntimeException e) {
            log.error("unexpected error while executing command '{}'", cmdName, e);
            return recordError(Errors.INTERNAL_ERROR);
        }
    }

    private Reply recordError(Reply reply) {
        ctx.stats().recordErrorReply();
        return reply;
    }

    private static boolean freesMemory(String name) {
        return "del".equals(name) || "unlink".equals(name) || "flushdb".equals(name);
    }
}
