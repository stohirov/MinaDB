package common;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;

import static java.nio.file.StandardOpenOption.APPEND;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link Log}
 * Sukhrob Tokhirov hates writing tests that's why
 * @author Claude
 */
class LogTest {
    private static final byte DELETE_ACTION = 1;
    private static final byte WRITE_ACTION = 2;

    /** [action][keyLength][valueLength][crc1] */
    private static final int HEADER_SIZE = 13;
    private static final int CRC_SIZE = 4;

    private static final String WRITE_FAILED = "Something went wrong while writing to the file!";
    private static final String OPEN_FAILED = "Could not open the file!";
    private static final String COMPACT_FAILED = "Something went wrong while compacting!";
    private static final String WRONG_POSITION = "Wrong position!";

    @TempDir
    Path dir;

    private Path file;
    private Path tmpFile;
    private Log log;

    @BeforeEach
    void setUp() {
        file = dir.resolve("mina.db");
        tmpFile = dir.resolve("mina.db.tmp");
        log = new Log(file.toString());
    }

    @AfterEach
    void tearDown() throws IOException {
        log.close();
    }

    @Nested
    @DisplayName("constructor")
    class Constructor {

        @Test
        void createsEmptyFile() throws IOException {
            assertTrue(Files.exists(file));
            assertEquals(0, Files.size(file));
        }

        @Test
        void deletesLeftoverCompactionFile() throws IOException {
            Files.write(tmpFile, record(WRITE_ACTION, "half", "done"));

            try (Log _ = new Log(file.toString())) {
                assertFalse(Files.exists(tmpFile));
            }
        }

        @Test
        void doesNotTouchMainFile() throws IOException {
            log.writeToFile("a", "1");
            byte[] before = Files.readAllBytes(file);

            try (Log _ = new Log(file.toString())) {
                assertArrayEquals(before, Files.readAllBytes(file));
            }
        }

        @Test
        void throwsWhenPathIsADirectory() {
            var ex = assertThrows(DbException.class, () -> new Log(dir.toString()));

            assertEquals(OPEN_FAILED, ex.getMessage());
        }

        @Test
        void throwsWhenParentDirectoryIsMissing() {
            Path orphan = dir.resolve("missing").resolve("mina.db");

            var ex = assertThrows(DbException.class, () -> new Log(orphan.toString()));

            assertEquals(OPEN_FAILED, ex.getMessage());
            assertFalse(Files.exists(orphan));
        }
    }

    @Nested
    @DisplayName("writeToFile")
    class WriteToFile {

        @Test
        void storesValue() {
            long pos = log.writeToFile("name", "mina");

            assertEquals(0, pos);
            assertEquals(Map.of("name", 0L), log.readAll());
            assertEquals("mina", log.readAt(pos));
        }

        @Test
        void returnsOffsetWhereEachRecordStarts() {
            long first = log.writeToFile("a", "1");
            long second = log.writeToFile("bb", "22");
            long third = log.writeToFile("a", "333");

            assertEquals(0, first);
            assertEquals(record(WRITE_ACTION, "a", "1").length, second);
            assertEquals(second + record(WRITE_ACTION, "bb", "22").length, third);
        }

        @Test
        void writesDocumentedRecordFormat() throws IOException {
            log.writeToFile("key", "value");

            assertArrayEquals(record(WRITE_ACTION, "key", "value"), Files.readAllBytes(file));
        }

        @Test
        void appendsWithoutTouchingPreviousRecords() throws IOException {
            log.writeToFile("a", "1");
            log.writeToFile("a", "2");

            assertArrayEquals(
                    concat(record(WRITE_ACTION, "a", "1"), record(WRITE_ACTION, "a", "2")),
                    Files.readAllBytes(file));
        }

        @ParameterizedTest
        @CsvSource({
                "'', value",
                "key, ''",
                "'', ''",
                "'key with spaces', 'line one\nline two'",
                "ключ, қиймат",
                "🔑, 🚀"
        })
        void roundTripsUnusualStrings(String key, String value) {
            long pos = log.writeToFile(key, value);

            assertEquals(Map.of(key, pos), log.readAll());
            assertEquals(value, log.readAt(pos));
        }

        @Test
        void roundTripsLargeValue() {
            String value = "x".repeat(1_000_000);

            long pos = log.writeToFile("big", value);

            assertEquals(Map.of("big", pos), log.readAll());
            assertEquals(value, log.readAt(pos));
        }

        @Test
        void rejectsNullKey() throws IOException {
            var ex = assertThrows(UnsupportedOperationException.class, () -> log.writeToFile(null, "value"));

            assertEquals("Please provide a key!", ex.getMessage());
            assertEquals(0, Files.size(file));
        }

        @Test
        void rejectsNullValue() throws IOException {
            var ex = assertThrows(UnsupportedOperationException.class, () -> log.writeToFile("key", null));

            assertEquals("Please provide a value!", ex.getMessage());
            assertEquals(0, Files.size(file));
        }

        @Test
        void throwsWhenLogIsClosed() throws IOException {
            log.close();

            var ex = assertThrows(DbException.class, () -> log.writeToFile("key", "value"));

            assertEquals(WRITE_FAILED, ex.getMessage());
            assertEquals(0, Files.size(file));
        }
    }

    @Nested
    @DisplayName("deleteFromFile")
    class DeleteFromFile {

        @Test
        void removesOnlyTheGivenKey() {
            log.writeToFile("a", "1");
            long b = log.writeToFile("b", "2");

            log.deleteFromFile("a");

            assertEquals(Map.of("b", b), log.readAll());
        }

        @Test
        void returnsOffsetOfTheDeleteRecord() {
            log.writeToFile("a", "1");

            long pos = log.deleteFromFile("a");

            assertEquals(record(WRITE_ACTION, "a", "1").length, pos);
        }

        @Test
        void appendsRecordWithEmptyValue() throws IOException {
            log.deleteFromFile("key");

            assertArrayEquals(record(DELETE_ACTION, "key", ""), Files.readAllBytes(file));
        }

        @Test
        void acceptsUnknownKey() {
            long a = log.writeToFile("a", "1");

            log.deleteFromFile("unknown");

            assertEquals(Map.of("a", a), log.readAll());
        }

        @Test
        void rejectsNullKey() throws IOException {
            var ex = assertThrows(UnsupportedOperationException.class, () -> log.deleteFromFile(null));

            assertEquals("Please provide a key!", ex.getMessage());
            assertEquals(0, Files.size(file));
        }

        @Test
        void throwsWhenLogIsClosed() throws IOException {
            log.close();

            var ex = assertThrows(DbException.class, () -> log.deleteFromFile("key"));

            assertEquals(WRITE_FAILED, ex.getMessage());
            assertEquals(0, Files.size(file));
        }
    }

    @Nested
    @DisplayName("readAll")
    class ReadAll {

        @Test
        void returnsEmptyMapWhenFileIsEmpty() {
            assertTrue(log.readAll().isEmpty());
        }

        @Test
        void pointsEachKeyAtItsLatestRecord() {
            log.writeToFile("a", "old");
            long b = log.writeToFile("b", "x");
            long latest = log.writeToFile("a", "new");

            assertEquals(Map.of("a", latest, "b", b), log.readAll());
            assertEquals(Map.of("a", "new", "b", "x"), values(log));
        }

        @Test
        void restoresKeyWrittenAgainAfterDelete() {
            log.writeToFile("a", "1");
            log.deleteFromFile("a");
            long pos = log.writeToFile("a", "2");

            assertEquals(Map.of("a", pos), log.readAll());
            assertEquals("2", log.readAt(pos));
        }

        @Test
        void readsDataWrittenByAnotherInstance() throws IOException {
            long pos = log.writeToFile("a", "1");

            try (Log other = new Log(file.toString())) {
                assertEquals(Map.of("a", pos), other.readAll());
                assertEquals("1", other.readAt(pos));
            }
        }

        @Test
        void doesNotModifyValidFile() throws IOException {
            log.writeToFile("a", "1");
            log.deleteFromFile("a");
            byte[] before = Files.readAllBytes(file);

            log.readAll();

            assertArrayEquals(before, Files.readAllBytes(file));
        }

        @Test
        void throwsWhenFileWasRemoved() throws IOException {
            Files.delete(file);

            var ex = assertThrows(DbException.class, log::readAll);

            assertEquals("Can't read the db file!", ex.getMessage());
        }
    }

    @Nested
    @DisplayName("readAt")
    class ReadAt {

        @Test
        void readsOlderVersionsStillInTheLog() {
            long old = log.writeToFile("a", "old");
            long latest = log.writeToFile("a", "new");

            assertEquals("old", log.readAt(old));
            assertEquals("new", log.readAt(latest));
        }

        @Test
        void rejectsOffsetOfDeleteRecord() {
            log.writeToFile("a", "1");
            long tombstone = log.deleteFromFile("a");

            var ex = assertThrows(DbException.class, () -> log.readAt(tombstone));

            assertEquals(WRONG_POSITION, ex.getMessage());
        }

        @Test
        void throwsWhenOffsetIsPastTheEnd() throws IOException {
            log.writeToFile("a", "1");
            long end = Files.size(file);

            var ex = assertThrows(DbException.class, () -> log.readAt(end));

            assertEquals(WRONG_POSITION, ex.getMessage());
        }

        @Test
        void throwsWhenRecordIsCutShort() throws IOException {
            byte[] full = record(WRITE_ACTION, "key", "value");
            Files.write(file, Arrays.copyOf(full, full.length - 1));

            var ex = assertThrows(DbException.class, () -> log.readAt(0));

            assertEquals(WRONG_POSITION, ex.getMessage());
        }

        @Test
        void throwsWhenFileIsEmpty() {
            var ex = assertThrows(DbException.class, () -> log.readAt(0));

            assertEquals(WRONG_POSITION, ex.getMessage());
        }

        @Test
        void detectsDamageInEveryByteAfterTheAction() throws IOException {
            byte[] valid = record(WRITE_ACTION, "key", "value");

            for (int offset = 1; offset < valid.length; offset++) {
                byte[] damaged = valid.clone();
                damaged[offset] ^= 1;
                Files.write(file, damaged);

                var ex = assertThrows(DbException.class, () -> log.readAt(0), "damaged byte " + offset);

                assertEquals("Data is corrupted!", ex.getMessage(), "damaged byte " + offset);
            }
        }

        @ParameterizedTest
        @ValueSource(bytes = {0, 3, -1, Byte.MIN_VALUE, Byte.MAX_VALUE})
        void rejectsUnknownAction(byte action) throws IOException {
            Files.write(file, record(action, "key", "value"));

            var ex = assertThrows(DbException.class, () -> log.readAt(0));

            assertEquals("Not supported actions!", ex.getMessage());
        }
    }

    @Nested
    @DisplayName("compact")
    class Compact {

        @Test
        void keepsOnlyLiveRecords() throws IOException {
            log.writeToFile("a", "1");
            log.writeToFile("a", "2");
            log.writeToFile("b", "x");
            log.deleteFromFile("b");
            log.writeToFile("c", "3");

            log.compact(log.readAll());

            assertEquals(Map.of("a", "2", "c", "3"), values(log));
            assertEquals(
                    record(WRITE_ACTION, "a", "2").length + record(WRITE_ACTION, "c", "3").length,
                    Files.size(file));
        }

        @Test
        void returnsOffsetsIntoTheCompactedFile() {
            log.writeToFile("a", "1");
            log.writeToFile("a", "2");
            log.writeToFile("b", "3");

            Map<String, Long> fresh = log.compact(log.readAll());

            assertEquals(log.readAll(), fresh);
            assertEquals("2", log.readAt(fresh.get("a")));
            assertEquals("3", log.readAt(fresh.get("b")));
        }

        @Test
        void removesTheTemporaryFile() {
            log.writeToFile("a", "1");

            log.compact(log.readAll());

            assertFalse(Files.exists(tmpFile));
        }

        @Test
        void emptiesFileWhenNothingIsLive() throws IOException {
            log.writeToFile("a", "1");
            log.deleteFromFile("a");

            assertTrue(log.compact(log.readAll()).isEmpty());

            assertEquals(0, Files.size(file));
        }

        @Test
        void acceptsNewWritesAfterCompaction() throws IOException {
            log.writeToFile("a", "1");
            log.writeToFile("a", "2");
            log.compact(log.readAll());
            long end = Files.size(file);

            long pos = log.writeToFile("b", "3");

            assertEquals(end, pos);
            assertEquals(Map.of("a", "2", "b", "3"), values(log));
        }

        @Test
        void leavesMainFileUntouchedWhenIndexIsStale() throws IOException {
            log.writeToFile("a", "1");
            long tombstone = log.deleteFromFile("a");
            byte[] before = Files.readAllBytes(file);

            var ex = assertThrows(DbException.class, () -> log.compact(Map.of("a", tombstone)));

            assertEquals(COMPACT_FAILED, ex.getMessage());
            assertArrayEquals(before, Files.readAllBytes(file));
        }

        @Test
        void leavesMainFileUntouchedWhenTemporaryFileCannotBeWritten() throws IOException {
            log.writeToFile("a", "1");
            log.writeToFile("a", "2");
            byte[] before = Files.readAllBytes(file);
            Files.createDirectory(tmpFile);

            var ex = assertThrows(DbException.class, () -> log.compact(log.readAll()));

            assertEquals(COMPACT_FAILED, ex.getMessage());
            assertArrayEquals(before, Files.readAllBytes(file));
        }
    }

    @Nested
    @DisplayName("recovery from an unfinished write")
    class TornWrite {

        @Test
        void dropsIncompleteLastRecordCutAtAnyByte() throws IOException {
            byte[] complete = record(WRITE_ACTION, "a", "1");
            byte[] torn = record(WRITE_ACTION, "key", "value");

            for (int length = 1; length < torn.length; length++) {
                Files.write(file, concat(complete, Arrays.copyOf(torn, length)));

                assertEquals(Map.of("a", 0L), log.readAll(), "cut after " + length + " bytes");
                assertArrayEquals(complete, Files.readAllBytes(file), "cut after " + length + " bytes");
            }
        }

        @Test
        void emptiesFileHoldingOnlyAnIncompleteRecord() throws IOException {
            Files.write(file, Arrays.copyOf(record(WRITE_ACTION, "key", "value"), HEADER_SIZE + 2));

            assertTrue(log.readAll().isEmpty());
            assertEquals(0, Files.size(file));
        }

        @Test
        void handlesLengthsWhoseSumOverflowsInt() throws IOException {
            Files.write(file, header(WRITE_ACTION, Integer.MAX_VALUE, Integer.MAX_VALUE));

            assertTrue(log.readAll().isEmpty());
            assertEquals(0, Files.size(file));
        }

        @Test
        void acceptsNewWritesAfterRecovery() throws IOException {
            long a = log.writeToFile("a", "1");
            long end = Files.size(file);
            Files.write(file, Arrays.copyOf(record(WRITE_ACTION, "b", "2"), HEADER_SIZE), APPEND);
            log.readAll();

            long c = log.writeToFile("c", "3");

            assertEquals(end, c);
            assertEquals(Map.of("a", a, "c", c), log.readAll());
            assertEquals(Map.of("a", "1", "c", "3"), values(log));
        }
    }

    @Nested
    @DisplayName("corruption detection")
    class Corruption {

        @Test
        void detectsDamageInEveryByteAfterTheAction() throws IOException {
            byte[] valid = record(WRITE_ACTION, "key", "value");

            for (int offset = 1; offset < valid.length; offset++) {
                byte[] damaged = valid.clone();
                damaged[offset] ^= 1;
                Files.write(file, damaged);

                var ex = assertThrows(DbException.class, log::readAll, "damaged byte " + offset);

                assertEquals("Data is corrupted!", ex.getMessage());
                assertArrayEquals(damaged, Files.readAllBytes(file), "corrupted file must be left as is");
            }
        }

        @Test
        void detectsActionSwappedForAnotherValidAction() throws IOException {
            byte[] damaged = record(WRITE_ACTION, "key", "value");
            damaged[0] = DELETE_ACTION;
            Files.write(file, damaged);

            var ex = assertThrows(DbException.class, log::readAll);

            assertEquals("Data is corrupted!", ex.getMessage());
        }

        @ParameterizedTest
        @ValueSource(bytes = {0, 3, -1, Byte.MIN_VALUE, Byte.MAX_VALUE})
        void rejectsUnknownAction(byte action) throws IOException {
            Files.write(file, record(action, "key", "value"));

            var ex = assertThrows(DbException.class, log::readAll);

            assertEquals("Not supported actions!", ex.getMessage());
        }

        @Test
        void detectsDamageInRecordFollowingValidOnes() throws IOException {
            byte[] damaged = record(WRITE_ACTION, "b", "2");
            damaged[HEADER_SIZE] ^= 1;
            Files.write(file, concat(record(WRITE_ACTION, "a", "1"), damaged));

            assertThrows(DbException.class, log::readAll);
        }
    }

    /** Resolves every offset from readAll to its value */
    private static Map<String, String> values(Log log) {
        Map<String, String> result = new HashMap<>();
        log.readAll().forEach((key, pos) -> result.put(key, log.readAt(pos)));
        return result;
    }

    /** Builds the on-disk format independently from Log, so format changes are noticed */
    private static byte[] record(byte action, String key, String value) {
        byte[] keyData = key.getBytes(StandardCharsets.UTF_8);
        byte[] valueData = value.getBytes(StandardCharsets.UTF_8);
        byte[] body = concat(keyData, valueData);

        return ByteBuffer.allocate(HEADER_SIZE + body.length + CRC_SIZE)
                .put(header(action, keyData.length, valueData.length))
                .put(body)
                .putInt(crc(body))
                .array();
    }

    private static byte[] header(byte action, int keyLength, int valueLength) {
        ByteBuffer buffer = ByteBuffer.allocate(HEADER_SIZE)
                .put(action)
                .putInt(keyLength)
                .putInt(valueLength);
        return buffer.putInt(crc(Arrays.copyOf(buffer.array(), HEADER_SIZE - CRC_SIZE))).array();
    }

    private static int crc(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int) crc.getValue();
    }

    private static byte[] concat(byte[] first, byte[] second) {
        return ByteBuffer.allocate(first.length + second.length).put(first).put(second).array();
    }
}
