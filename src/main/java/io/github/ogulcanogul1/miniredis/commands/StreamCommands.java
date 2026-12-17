package io.github.ogulcanogul1.miniredis.commands;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import io.github.ogulcanogul1.miniredis.storage.KeyspaceResult;
import io.github.ogulcanogul1.miniredis.storage.StreamEntry;
import io.github.ogulcanogul1.miniredis.storage.StreamId;
import io.github.ogulcanogul1.miniredis.util.Numbers;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Redis Stream commands: {@code XADD}, {@code XLEN}, and {@code XRANGE} (Faz 11.5). */
final class StreamCommands {

    private static final Bytes STAR = Bytes.ascii("*");
    private static final Bytes COUNT = Bytes.ascii("count");

    private static final Reply INVALID_ID = Reply.error("ERR Invalid stream ID specified as stream command argument");
    private static final Reply ID_ZERO = Reply.error("ERR The ID specified in XADD must be greater than 0-0");
    private static final Reply ID_TOO_SMALL =
            Reply.error("ERR The ID specified in XADD is equal or smaller than the target stream top item");

    private StreamCommands() {}

    static Reply xadd(CommandContext ctx, List<Bytes> argv) {
        if ((argv.size() & 1) == 0) {
            return Errors.wrongArity("xadd");
        }
        Bytes idRaw = argv.get(2);
        StreamId requestedId;
        if (idRaw.equals(STAR)) {
            requestedId = null;
        } else {
            Optional<StreamId> parsed = StreamId.parse(idRaw);
            if (parsed.isEmpty()) {
                return INVALID_ID;
            }
            if (parsed.get().equals(StreamId.ZERO)) {
                return ID_ZERO;
            }
            requestedId = parsed.get();
        }
        return switch (ctx.keyspace().streamAdd(argv.get(1), requestedId, argv.subList(3, argv.size()))) {
            case KeyspaceResult.WrongType() -> Errors.WRONGTYPE;
            case KeyspaceResult.Ok(var opt) ->
                opt.map(id -> Reply.bulk(id.toBytes())).orElse(ID_TOO_SMALL);
        };
    }

    static Reply xlen(CommandContext ctx, List<Bytes> argv) {
        return switch (ctx.keyspace().streamLen(argv.get(1))) {
            case KeyspaceResult.WrongType() -> Errors.WRONGTYPE;
            case KeyspaceResult.Ok(var len) -> Reply.integer(len);
        };
    }

    static Reply xrange(CommandContext ctx, List<Bytes> argv) {
        int count = -1;
        if (argv.size() == 6) {
            if (!argv.get(4).toLowerAscii().equals(COUNT)) {
                return Errors.SYNTAX;
            }
            byte[] rawCount = argv.get(5).toByteArray();
            OptionalLong parsedCount = Numbers.parseLong(rawCount, 0, rawCount.length);
            if (parsedCount.isEmpty() || parsedCount.getAsLong() < 0) {
                return Errors.NOT_INTEGER;
            }
            long c = parsedCount.getAsLong();
            count = c > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) c;
        } else if (argv.size() != 4) {
            return Errors.SYNTAX;
        }
        Optional<StreamId> start = StreamId.parseRangeBound(argv.get(2), true);
        Optional<StreamId> end = StreamId.parseRangeBound(argv.get(3), false);
        if (start.isEmpty() || end.isEmpty()) {
            return INVALID_ID;
        }
        return switch (ctx.keyspace().streamRange(argv.get(1), start.get(), end.get(), count)) {
            case KeyspaceResult.WrongType() -> Errors.WRONGTYPE;
            case KeyspaceResult.Ok(var entries) -> formatEntries(entries);
        };
    }

    private static Reply formatEntries(List<StreamEntry> entries) {
        List<Reply> outer = new ArrayList<>(entries.size());
        for (StreamEntry entry : entries) {
            List<Bytes> fvs = entry.fieldsAndValues();
            List<Reply> fields = new ArrayList<>(fvs.size());
            for (Bytes b : fvs) {
                fields.add(Reply.bulk(b));
            }
            outer.add(Reply.array(List.of(Reply.bulk(entry.id().toBytes()), Reply.array(fields))));
        }
        return Reply.array(outer);
    }
}
