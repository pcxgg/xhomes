package sh.pcx.xhomes.common.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * The on-disk copy of the writes the database has not taken yet, so a change made while the
 * database is down survives a restart of the server. {@link DataService} keeps it in step while
 * writes are stuck and replays it on start; the file only exists while there is something in it.
 *
 * <h2>Format</h2>
 * Big-endian, as {@link DataOutputStream} writes it: the magic number {@link #MAGIC}, the format
 * version {@link #FORMAT}, the number of entries, then per entry its kind (one byte, see
 * {@link PendingWrite#kind()}), the length of its payload and the payload. The length lets the
 * reader check that each entry was read exactly; a mismatch means the file is not what this
 * version of the plugin wrote. Bump {@link #FORMAT} when an entry's payload changes, and keep
 * reading the old one.
 *
 * <h2>Never crashing on a bad file</h2>
 * The file is written to a temporary file, flushed to the disk and moved over the old one, so a
 * crash leaves either the old or the new journal. A file that still cannot be read (truncated by
 * a full disk, written by a newer plugin version, or not a journal at all) is moved aside under a
 * name ending in {@code .unreadable-<time>} and reported; the plugin starts without it rather than
 * failing or overwriting it, so nothing is destroyed that someone could still recover.
 *
 * <p>Storage thread only, except {@link #load()}, which runs once on start.
 */
public final class PendingJournal {

    /** The journal's usual file name, in the plugin's data folder. */
    public static final String FILE_NAME = "pending-writes.bin";
    /** "PCXJ": a file that does not start with it is not a journal. */
    static final int MAGIC = 0x5043584A;
    /** The version of the file format this plugin writes and the newest it reads. */
    static final int FORMAT = 1;

    /** A journal that keeps nothing: for a read-only service, and for tests that do not need one. */
    public static final PendingJournal NONE = new PendingJournal(null, () -> 0);

    /**
     * What {@link #load()} found.
     *
     * @param writes  the writes to replay, in order; empty when there was no file or it was set aside
     * @param problem why the file could not be read and where it was moved, for the log; null when
     *                there was nothing wrong
     */
    public record Loaded(List<PendingWrite> writes, String problem) {
    }

    private final Path file;
    private final LongSupplier clock;

    /**
     * @param file  where the journal lives, usually {@code <data folder>/}{@value #FILE_NAME}
     * @param clock epoch milliseconds, for the name of a file that is set aside
     */
    public PendingJournal(Path file, LongSupplier clock) {
        this.file = file;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** The journal file; null for {@link #NONE}. */
    public Path file() {
        return file;
    }

    /** Whether this journal keeps anything at all. */
    public boolean enabled() {
        return file != null;
    }

    /**
     * Reads the journal. A missing file is an empty journal. An unreadable one is moved aside and
     * reported in {@link Loaded#problem()}; this never throws.
     */
    public Loaded load() {
        if (file == null || !Files.exists(file)) {
            return new Loaded(List.of(), null);
        }
        try {
            return new Loaded(read(Files.readAllBytes(file)), null);
        } catch (IOException | RuntimeException e) {
            String reason = e instanceof EOFException ? "it ends early (truncated)" : String.valueOf(e.getMessage());
            return new Loaded(List.of(), setAside(reason));
        }
    }

    private static List<PendingWrite> read(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != MAGIC) {
            throw new IOException("it is not a pending-writes journal");
        }
        int format = in.readInt();
        if (format < 1 || format > FORMAT) {
            throw new IOException("it has format version " + format + ", and this plugin reads up to " + FORMAT
                    + " (it was written by a newer version)");
        }
        int count = in.readInt();
        if (count < 0) {
            throw new IOException("it claims " + count + " entries");
        }
        List<PendingWrite> writes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int kind = in.readUnsignedByte();
            int length = in.readInt();
            if (length < 0 || length > in.available()) {
                throw new EOFException();
            }
            byte[] payload = in.readNBytes(length);
            DataInputStream entry = new DataInputStream(new ByteArrayInputStream(payload));
            writes.add(PendingWrite.read(kind, format, entry));
            if (entry.available() != 0) {
                throw new IOException("entry " + (i + 1) + " (kind " + kind + ") is longer than this plugin "
                        + "expects");
            }
        }
        if (in.available() != 0) {
            throw new IOException("it has data after its last entry");
        }
        return writes;
    }

    /** Moves the unreadable file out of the way and says so. */
    private String setAside(String reason) {
        Path aside = file.resolveSibling(file.getFileName() + ".unreadable-" + clock.getAsLong());
        try {
            Files.move(file, aside, StandardCopyOption.REPLACE_EXISTING);
            return file.getFileName() + " cannot be read: " + reason + ". It was moved to " + aside.getFileName()
                    + " and the changes in it are not replayed; keep that file if you need to recover them.";
        } catch (IOException e) {
            return file.getFileName() + " cannot be read: " + reason + ", and it could not be moved aside ("
                    + e.getMessage() + "). The changes in it are not replayed; move or delete the file.";
        }
    }

    /**
     * Replaces the journal with {@code writes}; an empty list deletes the file. Written to a
     * temporary file, flushed and moved into place, so the journal is never half written.
     */
    public void save(List<PendingWrite> writes) throws IOException {
        if (file == null) {
            return;
        }
        if (writes.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MAGIC);
        out.writeInt(FORMAT);
        out.writeInt(writes.size());
        for (PendingWrite write : writes) {
            ByteArrayOutputStream payload = new ByteArrayOutputStream();
            write.writeTo(new DataOutputStream(payload));
            out.writeByte(write.kind());
            out.writeInt(payload.size());
            payload.writeTo(out);
        }
        out.flush();

        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes.toByteArray());
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
