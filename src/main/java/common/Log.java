package common;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;

import static java.nio.file.StandardOpenOption.*;

public class Log implements AutoCloseable{
    private static final byte DELETE_ACTION = 1;
    private static final byte WRITE_ACTION = 2;

    private final Path mainFilePath;
    private final Path tmpFilePath;

    private FileChannel channel;
    private FileChannel lockChannel;
    private FileLock lock;

    public Log(String filePath) {
        this.mainFilePath = Path.of(filePath);
        this.tmpFilePath = Path.of(filePath + ".tmp");
        deleteTmpIfExists();

        try {
            this.channel = FileChannel.open(mainFilePath, CREATE, READ, WRITE);
            this.lockChannel = FileChannel.open(Path.of(filePath + ".lock"), CREATE, WRITE);
            this.lock = lockChannel.tryLock();
            if (lock == null) {
                lockChannel.close();
                throw new DbException("Database is already open in another program!");
            }
        } catch (IOException ex) {
            throw new DbException("Could not open the file!");
        }
    }

    /**
     * Method for reading all of the data from file for inMemory db
     */
    public Map<String, Long> readAll() {
        Map<String, Long> map = new HashMap<>();
        try {
            long size = Files.size(mainFilePath);
            long pos = 0;

            while (pos < size) {
                Record record = readRecord(pos);

                if (record == null) break;
                if (record.action() == WRITE_ACTION) {
                    map.put(record.key(), pos);
                } else {
                    map.remove(record.key());
                }

                pos += record.size();
            }

            if (pos < size) {
                channel.truncate(pos);
            }
        }  catch (IOException ex) {
            throw new DbException("Can't read the db file!");
        }

        return map;
    }

    public String readAt(long pos) {
        Record record = readRecord(pos);
        if (record == null || record.action() != WRITE_ACTION) throw new DbException("Wrong position!");
        return new String(record.value(), StandardCharsets.UTF_8);
    }

    /**
     * Just a public method for writing. calls internal private method
     */
    public long writeToFile(String key, String value) {
        if (Objects.isNull(key)) throw new UnsupportedOperationException("Please provide a key!");
        if (Objects.isNull(value)) throw new UnsupportedOperationException("Please provide a value!");
        return append(key, value, WRITE_ACTION);
    }

    /**
     * Just a public method for deleting something. uses the same method
     * as write public method
     */
    public long deleteFromFile(String key) {
        if (Objects.isNull(key)) throw new UnsupportedOperationException("Please provide a key!");
        return append(key, null, DELETE_ACTION);
    }

    public Map<String, Long> compact(Map<String, Long> currentData) {
        deleteTmpIfExists();
        Map<String, Long> fresh;
        try (Log tmp = new Log(tmpFilePath.toString())) {
            for (String key: currentData.keySet()) {
                tmp.writeRecord(key.getBytes(StandardCharsets.UTF_8),
                        readAt(currentData.get(key)).getBytes(StandardCharsets.UTF_8), WRITE_ACTION);
            }

            fresh = tmp.readAll();

            if (!fresh.keySet().equals(currentData.keySet())) {
                throw new DbException("Compaction failed!");
            }

            for (String key: fresh.keySet()) {
                String newValue = tmp.readAt(fresh.get(key));
                String oldValue = readAt(currentData.get(key));
                if (!newValue.equals(oldValue)) throw new DbException("Compaction failed!");
            }
        } catch (Exception ex) {
            throw new DbException("Something went wrong while compacting!");
        }

        try {
            channel.close();
            Files.move(tmpFilePath, mainFilePath, StandardCopyOption.ATOMIC_MOVE);
            channel = FileChannel.open(mainFilePath, READ, WRITE);
        } catch (IOException ex) {
            throw new DbException("Something went wrong while compaction!");
        }

        return fresh;
    }

    /**
     * Main writer for both writing and deleting actions.
     * New format: [action][keyLength][valueLength][crc1] [keyData][valueData][crc2]
     */
    private long append(String key, String value, byte action) {
        checkAction(action);
        long before = -1;
        try  {
            before = channel.size();

            byte[] keyData = key.getBytes(StandardCharsets.UTF_8);
            byte[] valueData = action == DELETE_ACTION ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);

            writeRecord(keyData, valueData, action);

            return before;
        } catch (IOException ex) {
            if (before >= 0) {
                try {
                    channel.truncate(before);
                } catch (IOException e) {
                    throw new DbException("Something went wrong while truncating the file!");
                }
            }
            throw new DbException("Something went wrong while writing to the file!");
        }
    }

    private Record readRecord(long pos) {
        try {
            long left = channel.size() - pos;
            if (left < 13) return null;
            CRC32 crc = new CRC32();
            ByteBuffer header = readFully(pos, 13);

            byte action = header.get();
            checkAction(action);

            int keyLength = header.getInt();
            int valueLength = header.getInt();
            int savedA = header.getInt();
            crc.update(header.array(), 0, 9);
            if ((int) crc.getValue() != savedA) throw new DbException("Data is corrupted!");
            left -= 13;
            pos += 13;

            crc.reset();

            long dataSize = keyLength + valueLength + 4;
            if (dataSize > left) return null;
            ByteBuffer data = readFully(pos, (int) dataSize);
            byte[] keyData = new byte[keyLength];
            byte[] valueData = new byte[valueLength];

            data.get(keyData, 0, keyLength);
            data.get(valueData);
            crc.update(data.array(), 0, keyLength + valueLength);

            int savedB = data.getInt();
            if ((int) crc.getValue() != savedB) throw new DbException("Data is corrupted!");

            return new Record(action, new String(keyData, StandardCharsets.UTF_8),
                    valueData, 13 + keyLength + valueLength + 4);
        } catch (IOException ex) {
            throw new DbException("Something went wrong!");
        }
    }

    private void writeRecord(byte[] key, byte[] value, byte action) throws IOException {
        int keyLength = key.length;
        int valueLength = value.length;
        ByteBuffer buf = ByteBuffer.allocate(17 + keyLength + valueLength);
        buf.put(action).putInt(keyLength).putInt(valueLength);

        CRC32 crc = new CRC32();
        crc.update(buf.array(), 0, 9);
        int checkA = (int) crc.getValue();
        buf.putInt(checkA);
        crc.reset();

        buf.put(key);
        buf.put(value);
        crc.update(key);
        crc.update(value);
        int checkB = (int) crc.getValue();
        buf.putInt(checkB);

        buf.flip();
        long pos = channel.size();
        while (buf.hasRemaining()) pos += channel.write(buf, pos);
        channel.force(true);
    }

    private ByteBuffer readFully(long pos, int size){
        ByteBuffer buf = ByteBuffer.allocate(size);
        while (buf.hasRemaining()) {
            try {
                int n = channel.read(buf, pos + buf.position());
                if (n < 0) throw new EOFException();
            } catch (IOException ex) {
                throw new DbException("Something went wrong while reading!");
            }
        }

        return buf.flip();
    }

    /**
     * Check if we allow those actions or not
     */
    private void checkAction(byte action) {
        if (action != DELETE_ACTION && action != WRITE_ACTION) {
            throw new DbException("Not supported actions!");
        }
    }

    private void deleteTmpIfExists() {
        try {
            Files.deleteIfExists(tmpFilePath);
        } catch (IOException _) {
        }
    }

    @Override
    public void close() throws IOException {
        channel.close();
        lock.close();
        lockChannel.close();
    }
}
