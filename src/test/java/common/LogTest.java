package common;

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

    @TempDir
    Path dir;

    private Path file;
    private Log log;

    @BeforeEach
    void setUp() {
        file = dir.resolve("mina.db");
        log = new Log(file.toString());
    }

    @Nested
    @DisplayName("writeToFile")
    class WriteToFile {

        @Test
        void createsFileAndStoresValue() {
            assertTrue(log.writeToFile("name", "mina"));

            assertTrue(Files.exists(file));
            assertEquals(Map.of("name", "mina"), log.readAll());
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
            assertTrue(log.writeToFile(key, value));

            assertEquals(Map.of(key, value), log.readAll());
        }

        @Test
        void roundTripsValueLargerThanStreamBuffers() {
            String value = "x".repeat(1_000_000);

            assertTrue(log.writeToFile("big", value));

            assertEquals(Map.of("big", value), log.readAll());
        }

        @Test
        void rejectsNullKey() {
            var ex = assertThrows(UnsupportedOperationException.class, () -> log.writeToFile(null, "value"));

            assertEquals("Please provide a key!", ex.getMessage());
            assertFalse(Files.exists(file));
        }

        @Test
        void rejectsNullValue() {
            var ex = assertThrows(UnsupportedOperationException.class, () -> log.writeToFile("key", null));

            assertEquals("Please provide a value!", ex.getMessage());
            assertFalse(Files.exists(file));
        }

        @Test
        void returnsFalseWhenFileCannotBeOpened() {
            assertFalse(new Log(dir.toString()).writeToFile("key", "value"));
        }

        @Test
        void returnsFalseWhenParentDirectoryIsMissing() {
            Path orphan = dir.resolve("missing").resolve("mina.db");

            assertFalse(new Log(orphan.toString()).writeToFile("key", "value"));
            assertFalse(Files.exists(orphan));
        }
    }

    @Nested
    @DisplayName("deleteFromFile")
    class DeleteFromFile {

        @Test
        void removesOnlyTheGivenKey() {
            log.writeToFile("a", "1");
            log.writeToFile("b", "2");

            assertTrue(log.deleteFromFile("a"));

            assertEquals(Map.of("b", "2"), log.readAll());
        }

        @Test
        void appendsRecordWithEmptyValue() throws IOException {
            log.deleteFromFile("key");

            assertArrayEquals(record(DELETE_ACTION, "key", ""), Files.readAllBytes(file));
        }

        @Test
        void acceptsUnknownKey() {
            log.writeToFile("a", "1");

            assertTrue(log.deleteFromFile("unknown"));

            assertEquals(Map.of("a", "1"), log.readAll());
        }

        @Test
        void rejectsNullKey() {
            var ex = assertThrows(UnsupportedOperationException.class, () -> log.deleteFromFile(null));

            assertEquals("Please provide a key!", ex.getMessage());
            assertFalse(Files.exists(file));
        }

        @Test
        void returnsFalseWhenFileCannotBeOpened() {
            assertFalse(new Log(dir.toString()).deleteFromFile("key"));
        }
    }

    @Nested
    @DisplayName("readAll")
    class ReadAll {

        @Test
        void returnsEmptyMapWhenFileIsMissing() {
            assertTrue(log.readAll().isEmpty());
            assertFalse(Files.exists(file), "reading must not create the file");
        }

        @Test
        void returnsEmptyMapWhenFileIsEmpty() throws IOException {
            Files.createFile(file);

            assertTrue(log.readAll().isEmpty());
        }

        @Test
        void keepsLatestValueForKey() {
            log.writeToFile("a", "old");
            log.writeToFile("a", "new");

            assertEquals(Map.of("a", "new"), log.readAll());
        }

        @Test
        void restoresKeyWrittenAgainAfterDelete() {
            log.writeToFile("a", "1");
            log.deleteFromFile("a");
            log.writeToFile("a", "2");

            assertEquals(Map.of("a", "2"), log.readAll());
        }

        @Test
        void readsDataWrittenByAnotherInstance() {
            log.writeToFile("a", "1");

            assertEquals(Map.of("a", "1"), new Log(file.toString()).readAll());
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
        void throwsWhenFileCannotBeRead() throws IOException {
            Files.createFile(file); // keeps the directory non-empty
            Log directoryLog = new Log(dir.toString());

            var ex = assertThrows(DbException.class, directoryLog::readAll);

            assertEquals("Can't read the db file!", ex.getMessage());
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

                assertEquals(Map.of("a", "1"), log.readAll(), "cut after " + length + " bytes");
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
            log.writeToFile("a", "1");
            Files.write(file, Arrays.copyOf(record(WRITE_ACTION, "b", "2"), HEADER_SIZE), APPEND);
            log.readAll();

            assertTrue(log.writeToFile("c", "3"));

            assertEquals(Map.of("a", "1", "c", "3"), log.readAll());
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
