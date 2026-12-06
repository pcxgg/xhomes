package sh.pcx.xhomes.common.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sh.pcx.xhomes.common.model.Home;

/** The on-disk journal of writes the database has not taken yet. */
class PendingJournalTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final long NOW = 1_700_000_000_000L;

    @TempDir
    Path folder;

    private Path file() {
        return folder.resolve(PendingJournal.FILE_NAME);
    }

    private PendingJournal journal() {
        return new PendingJournal(file(), () -> NOW);
    }

    private static PendingWrite set(UUID player, String name, long at) {
        return new PendingWrite.SetHome(Home.create(player, name, "wörld ✓", 1.5, 64, -3.25, 90f, -45f, at), 3,
                new CompletableFuture<>());
    }

    private static PendingWrite delete(UUID player, String name, long at) {
        return new PendingWrite.DeleteHome(player, name, at, new CompletableFuture<>());
    }

    /** The fields that reach the disk; the futures do not. */
    private static List<String> described(List<PendingWrite> writes) {
        return writes.stream().map(write -> switch (write) {
            case PendingWrite.SetHome home -> "set " + home.home() + " limit " + home.limit();
            case PendingWrite.DeleteHome home -> "delete " + home.player() + "/" + home.name() + "/" + home.at();
        }).toList();
    }

    @Test
    void writesComeBackInOrderWithTheirFields() throws IOException {
        List<PendingWrite> writes = List.of(set(ALICE, "base", 1000), delete(BOB, "mine", 2000),
                set(ALICE, "farm", 3000));
        journal().save(writes);

        PendingJournal.Loaded loaded = journal().load();

        assertNull(loaded.problem());
        assertEquals(described(writes), described(loaded.writes()));
    }

    @Test
    void noFileIsAnEmptyJournal() {
        PendingJournal.Loaded loaded = journal().load();
        assertEquals(List.of(), loaded.writes());
        assertNull(loaded.problem());
    }

    @Test
    void anEmptyQueueDeletesTheFile() throws IOException {
        journal().save(List.of(set(ALICE, "base", 1000)));
        assertTrue(Files.exists(file()));

        journal().save(List.of());

        assertFalse(Files.exists(file()));
    }

    @Test
    void theFileIsWrittenThroughATemporaryFileThatDoesNotStayBehind() throws IOException {
        journal().save(List.of(set(ALICE, "base", 1000)));
        journal().save(List.of(delete(BOB, "mine", 2000)));

        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(PendingJournal.FILE_NAME), files.map(p -> p.getFileName().toString()).toList());
        }
        assertEquals(List.of("delete " + BOB + "/mine/2000"), described(journal().load().writes()));
    }

    @Test
    void aTruncatedFileIsSetAsideAndReportedInsteadOfFailingTheStart() throws IOException {
        journal().save(List.of(set(ALICE, "base", 1000), delete(BOB, "mine", 2000)));
        byte[] whole = Files.readAllBytes(file());
        Files.write(file(), Arrays.copyOf(whole, whole.length - 5));

        PendingJournal.Loaded loaded = journal().load();

        assertEquals(List.of(), loaded.writes());
        assertTrue(loaded.problem().contains("truncated"), loaded.problem());
        assertFalse(Files.exists(file()), "out of the way of the next journal");
        Path aside = folder.resolve(PendingJournal.FILE_NAME + ".unreadable-" + NOW);
        assertArrayEquals(Arrays.copyOf(whole, whole.length - 5), Files.readAllBytes(aside), "kept, not deleted");
        assertTrue(loaded.problem().contains(aside.getFileName().toString()), loaded.problem());
    }

    @Test
    void aFileFromANewerFormatIsSetAsideAndReported() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(PendingJournal.MAGIC);
        out.writeInt(PendingJournal.FORMAT + 1);
        out.writeInt(0);
        Files.write(file(), bytes.toByteArray());

        PendingJournal.Loaded loaded = journal().load();

        assertEquals(List.of(), loaded.writes());
        assertTrue(loaded.problem().contains("newer version"), loaded.problem());
        assertTrue(Files.exists(folder.resolve(PendingJournal.FILE_NAME + ".unreadable-" + NOW)));
    }

    @Test
    void anEntryOfAnUnknownKindIsSetAsideAndReported() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(PendingJournal.MAGIC);
        out.writeInt(PendingJournal.FORMAT);
        out.writeInt(1);
        out.writeByte(200);
        out.writeInt(0);
        Files.write(file(), bytes.toByteArray());

        PendingJournal.Loaded loaded = journal().load();

        assertEquals(List.of(), loaded.writes());
        assertTrue(loaded.problem().contains("type 200"), loaded.problem());
    }

    @Test
    void aFileThatIsNotAJournalIsSetAsideAndReported() throws IOException {
        Files.writeString(file(), "hello, this is not a journal");

        PendingJournal.Loaded loaded = journal().load();

        assertEquals(List.of(), loaded.writes());
        assertTrue(loaded.problem().contains("not a pending-writes journal"), loaded.problem());
    }

    @Test
    void theNoneJournalKeepsNothing() throws IOException {
        PendingJournal.NONE.save(List.of(set(ALICE, "base", 1000)));
        assertEquals(List.of(), PendingJournal.NONE.load().writes());
        assertFalse(PendingJournal.NONE.enabled());
    }
}
