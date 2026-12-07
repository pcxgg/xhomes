package sh.pcx.xhomes.common.service;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import sh.pcx.xhomes.common.model.Home;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.StorageException;

/**
 * A write that is already in the {@link DataService} cache but not yet in the database. Writes
 * are replayed in order and each one is idempotent, so a retry after an ambiguous failure is
 * safe. There is one record per kind of write.
 *
 * <h2>Time-stamped, so a replay never undoes a newer change</h2>
 * A write carries the time it was made on the storage clock ({@link DataService#now()}), and its
 * SQL only acts on rows that are older ({@code WHERE ... AND updated_at <= ?}). A write that
 * waited out an outage in the queue or the journal therefore never overwrites, or deletes, a
 * home that another server changed after it, and a retry of a write that did go through changes
 * nothing.
 *
 * <h2>The answer is every home of the player</h2>
 * {@link #apply} returns the player's homes as the database holds them after the write, not just
 * the one it touched; {@link RowCache#put} makes them the cached ones. That one rule covers a
 * delete (the home is simply absent; no homes left removes the player) and a home the database
 * refused for the limit: in every case the cache ends up as the database decided.
 *
 * <p>Each write can be put in the {@link PendingJournal} and read back after a restart: it has a
 * {@link #kind()} of its own, writes its fields in {@link #writeTo} and reads them in the same
 * order in {@link #read}. Only the data goes to disk; whoever waited for the outcome (a future) is
 * gone after a restart, so a replayed write is announced through {@link DataService}'s listener.
 */
public sealed interface PendingWrite {

    /**
     * Writes it. Storage thread only.
     *
     * @return the homes of {@link #player()} as the database holds them afterwards, which replace
     *         the cached ones (unless later writes for the same player are still queued)
     */
    List<Home> apply(DataStorage storage) throws StorageException;

    /** "the home base of 0000-...", for the log. */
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
     * Whoever made the write learns what the database holds after it, or empty when the database
     * could not take it at the time. Done already means the write is late: its maker was told
     * "unknown" (or it came back from the journal).
     */
    CompletableFuture<Optional<List<Home>>> stored();

    /**
     * Rebuilds a journalled write of type {@code kind}, written in journal format {@code format}.
     *
     * @throws IOException for a kind this version does not know (a newer plugin wrote it)
     */
    static PendingWrite read(int kind, int format, DataInputStream in) throws IOException {
        return switch (kind) {
            case SetHome.KIND -> SetHome.read(in);
            case DeleteHome.KIND -> DeleteHome.read(in);
            default -> throw new IOException("it holds a change of type " + kind + ", which this version of the "
                    + "plugin does not know (it was written by a newer version)");
        };
    }

    /**
     * The write is in the database; {@code homes} is what {@link #apply} returned. Called on the
     * storage thread, outside the service's lock.
     */
    default void saved(List<Home> homes) {
        stored().complete(Optional.of(homes));
    }

    /**
     * The write could not be saved now (the database is failing). It stays queued and is retried,
     * but whoever waits for its outcome should not wait for the database to come back. Called
     * outside the service's lock; may be called more than once.
     */
    default void delayed() {
        stored().complete(Optional.empty());
    }

    private static void writeUuid(DataOutputStream out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    /**
     * A player set a home: a new one, or an existing one moved to a new place.
     *
     * @param home  the home as it should be stored; its {@code updatedAt} is the time of this write
     * @param limit the player's limit when they set it, checked again by the database
     */
    record SetHome(Home home, int limit, CompletableFuture<Optional<List<Home>>> stored) implements PendingWrite {

        static final int KIND = 1;

        /** A journalled write; nobody waits for its outcome any more. */
        static SetHome read(DataInputStream in) throws IOException {
            UUID owner = readUuid(in);
            String name = in.readUTF();
            String world = in.readUTF();
            double x = in.readDouble();
            double y = in.readDouble();
            double z = in.readDouble();
            float yaw = in.readFloat();
            float pitch = in.readFloat();
            long at = in.readLong();
            int limit = in.readInt();
            return new SetHome(Home.create(owner, name, world, x, y, z, yaw, pitch, at), limit,
                    new CompletableFuture<>());
        }

        @Override
        public UUID player() {
            return home.owner();
        }

        @Override
        public int kind() {
            return KIND;
        }

        @Override
        public void writeTo(DataOutputStream out) throws IOException {
            writeUuid(out, home.owner());
            out.writeUTF(home.name());
            out.writeUTF(home.world());
            out.writeDouble(home.x());
            out.writeDouble(home.y());
            out.writeDouble(home.z());
            out.writeFloat(home.yaw());
            out.writeFloat(home.pitch());
            out.writeLong(home.updatedAt());
            out.writeInt(limit);
        }

        @Override
        public List<Home> apply(DataStorage storage) throws StorageException {
            return storage.setHome(home, limit);
        }

        @Override
        public String describe() {
            return "home " + home.name() + " of " + home.owner();
        }
    }

    /**
     * A player deleted a home.
     *
     * @param at the time of the delete (storage clock); a home set after it is kept
     */
    record DeleteHome(UUID player, String name, long at, CompletableFuture<Optional<List<Home>>> stored)
            implements PendingWrite {

        static final int KIND = 2;

        /** A journalled write; nobody waits for its outcome any more. */
        static DeleteHome read(DataInputStream in) throws IOException {
            UUID owner = readUuid(in);
            String name = in.readUTF();
            long at = in.readLong();
            return new DeleteHome(owner, name, at, new CompletableFuture<>());
        }

        @Override
        public int kind() {
            return KIND;
        }

        @Override
        public void writeTo(DataOutputStream out) throws IOException {
            writeUuid(out, player);
            out.writeUTF(name);
            out.writeLong(at);
        }

        @Override
        public List<Home> apply(DataStorage storage) throws StorageException {
            return storage.deleteHome(player, name, at);
        }

        @Override
        public String describe() {
            return "deletion of the home " + name + " of " + player;
        }
    }
}
