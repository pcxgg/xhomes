package sh.pcx.xhomes.common.service;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import sh.pcx.xhomes.common.model.PlayerRecord;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.StorageException;

/**
 * A write that is already in the {@link DataService} cache but not yet in the database. Writes
 * are replayed in order and each one is idempotent, so a retry after an ambiguous failure is
 * safe. Add one record per kind of write your feature makes.
 *
 * <p>Each write can be put in the {@link PendingJournal} and read back after a restart: give it a
 * {@link #kind()} of its own, write its fields in {@link #writeTo} and read them in the same order
 * in {@link #read}. Only the data goes to disk; whoever waited for the outcome (a future) is gone
 * after a restart, so a replayed write is announced through {@link DataService}'s listener.
 *
 * <p>TEMPLATE-SAMPLE: {@link PlayerRecord}, the row a write returns, and {@link RecordJoin} are
 * the sample feature's; use your own row type and write records.
 */
public sealed interface PendingWrite {

    /**
     * Writes it. Storage thread only.
     *
     * @return the row as the database holds it afterwards, which replaces the cached one (unless
     *         later writes for the same player are still queued); empty when the write has no
     *         row to report
     */
    Optional<PlayerRecord> apply(DataStorage storage) throws StorageException;

    /** "the join of Alice", for the log. */
    String describe();

    /** The player the write is about; the cache keeps its own value for them until it is saved. */
    UUID player();

    /**
     * The entry type in the journal, 1 to 255. Unique per record and never reused for something
     * else, or a journal left by an older version would be misread.
     */
    int kind();

    /** Writes the fields {@link #read} needs to rebuild the write, for the journal. */
    void writeTo(DataOutputStream out) throws IOException;

    /**
     * Rebuilds a journalled write of type {@code kind}, written in journal format {@code format}.
     *
     * @throws IOException for a kind this version does not know (a newer plugin wrote it)
     */
    static PendingWrite read(int kind, int format, DataInputStream in) throws IOException {
        return switch (kind) {
            // TEMPLATE-SAMPLE: one case per write record.
            case RecordJoin.KIND -> RecordJoin.read(in);
            default -> throw new IOException("it holds a change of type " + kind + ", which this version of the "
                    + "plugin does not know (it was written by a newer version)");
        };
    }

    /**
     * The write is in the database; {@code stored} is what {@link #apply} returned. Called on the
     * storage thread, outside the service's lock.
     */
    default void saved(Optional<PlayerRecord> stored) {
    }

    /**
     * The write could not be saved now (the database is failing). It stays queued and is retried,
     * but whoever waits for its outcome should not wait for the database to come back. Called
     * outside the service's lock; may be called more than once.
     */
    default void delayed() {
    }

    // TEMPLATE-SAMPLE: the sample feature's one write. Replace it with your own.

    /**
     * A player joined.
     *
     * @param stored completes with the row as the database holds it after this join, or empty
     *               when the database could not take the join at the time (see
     *               {@link DataService#recordJoin})
     */
    record RecordJoin(UUID player, String name, long at, CompletableFuture<Optional<PlayerRecord>> stored)
            implements PendingWrite {

        static final int KIND = 1;

        /** A journalled join; nobody waits for its outcome any more. */
        static RecordJoin read(DataInputStream in) throws IOException {
            UUID player = new UUID(in.readLong(), in.readLong());
            String name = in.readUTF();
            long at = in.readLong();
            return new RecordJoin(player, name, at, new CompletableFuture<>());
        }

        @Override
        public int kind() {
            return KIND;
        }

        @Override
        public void writeTo(DataOutputStream out) throws IOException {
            out.writeLong(player.getMostSignificantBits());
            out.writeLong(player.getLeastSignificantBits());
            out.writeUTF(name);
            out.writeLong(at);
        }

        @Override
        public Optional<PlayerRecord> apply(DataStorage storage) throws StorageException {
            return Optional.of(storage.recordJoin(player, name, at));
        }

        @Override
        public void saved(Optional<PlayerRecord> row) {
            stored.complete(row);
        }

        @Override
        public void delayed() {
            stored.complete(Optional.empty());
        }

        @Override
        public String describe() {
            return "join of " + name;
        }
    }
}
