package io.github.ogulcanogul1.miniredis.commands;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.storage.KeyspaceResult;
import io.github.ogulcanogul1.miniredis.util.Numbers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.OptionalLong;

/** RedisBloom-compatible {@code BF.RESERVE}, {@code BF.ADD}, and {@code BF.EXISTS} commands (Faz 11.3). */
final class BloomCommands {

    private static final Reply BAD_ERROR_RATE = Reply.error("ERR (0 < error rate range < 1)");
    private static final Reply BAD_CAPACITY = Reply.error("ERR (capacity should be larger than 0)");
    private static final Reply ITEM_EXISTS = Reply.error("ERR item exists");

    private BloomCommands() {}

    static Reply reserve(CommandContext ctx, List<Bytes> argv) {
        double errorRate;
        try {
            errorRate = Double.parseDouble(argv.get(2).decode(StandardCharsets.US_ASCII));
        } catch (NumberFormatException e) {
            return Reply.error("ERR bad error rate");
        }
        if (!(errorRate > 0.0 && errorRate < 1.0) || Double.isNaN(errorRate)) {
            return BAD_ERROR_RATE;
        }
        byte[] capRaw = argv.get(3).toByteArray();
        OptionalLong parsedCap = Numbers.parseLong(capRaw, 0, capRaw.length);
        if (parsedCap.isEmpty()) {
            return Reply.error("ERR bad capacity");
        }
        long capacity = parsedCap.getAsLong();
        if (capacity < 1) {
            return BAD_CAPACITY;
        }
        KeyspaceResult<Boolean> res = ctx.keyspace().bloomReserve(argv.get(1), errorRate, capacity);
        return switch (res) {
            case KeyspaceResult.WrongType<Boolean> ignored -> Errors.WRONGTYPE;
            case KeyspaceResult.Ok<Boolean> ok -> ok.value() ? Reply.OK : ITEM_EXISTS;
        };
    }

    static Reply add(CommandContext ctx, List<Bytes> argv) {
        KeyspaceResult<Boolean> res = ctx.keyspace().bloomAdd(argv.get(1), argv.get(2));
        return switch (res) {
            case KeyspaceResult.WrongType<Boolean> ignored -> Errors.WRONGTYPE;
            case KeyspaceResult.Ok<Boolean> ok -> Reply.integer(ok.value() ? 1 : 0);
        };
    }

    static Reply exists(CommandContext ctx, List<Bytes> argv) {
        KeyspaceResult<Boolean> res = ctx.keyspace().bloomExists(argv.get(1), argv.get(2));
        return switch (res) {
            case KeyspaceResult.WrongType<Boolean> ignored -> Errors.WRONGTYPE;
            case KeyspaceResult.Ok<Boolean> ok -> Reply.integer(ok.value() ? 1 : 0);
        };
    }
}
