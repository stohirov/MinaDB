package common;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

import static java.nio.file.StandardOpenOption.WRITE;

public class Log {
    private static final byte DELETE_ACTION = 1;
    private static final byte WRITE_ACTION = 2;

    private final Path mainFilePath;
    private final Path tmpFilePath;

    public Log(String filePath) {
        this.mainFilePath = Path.of(filePath);
        this.tmpFilePath = Path.of(filePath + ".tmp");
        deleteTmpIfExists();
    }

    /**
     * Method for reading all of the data from file for inMemory db
     */
    public Map<String, Long> readAll() {
        Map<String, Long> map = new HashMap<>();
        CRC32 crc = new CRC32();
        try (var fis = Files.newInputStream(mainFilePath);
            CheckedInputStream cis = new CheckedInputStream(new BufferedInputStream(fis), crc);
            DataInputStream in = new DataInputStream(cis)) {
            long size = Files.size(mainFilePath);
            long pos = 0;

            while (pos < size) {
                long left = size - pos;

                crc.reset();

                if (left < 13) break;

                byte action = in.readByte();
                checkAction(action);

                int keyLength = in.readInt();
                int valueLength = in.readInt();

                int actualA = (int) crc.getValue();
                int savedA = in.readInt();
                if (actualA != savedA) throw new DbException("Data is corrupted!");
                left -= 13;

                crc.reset();

                if ((long) keyLength + valueLength + 4 > left) break;
                byte[] keyData = new byte[keyLength];
                byte[] valueData = new byte[valueLength];

                in.readFully(keyData);
                in.readFully(valueData);

                int actualB = (int) crc.getValue();
                int savedB = in.readInt();
                if (actualB != savedB) throw new DbException("Data is corrupted!");

                String key = new String(keyData, StandardCharsets.UTF_8);
                if (action == WRITE_ACTION) {
                    map.put(key, pos);
                } else {
                    map.remove(key);
                }

                pos += 1 + 4 + 4 + 4 + keyLength + valueLength + 4;
            }

            if (pos < size) {
                try (FileChannel channel = FileChannel.open(mainFilePath, WRITE)) {
                    channel.truncate(pos);
                }
            }
        } catch (NoSuchFileException ex) {
            return new HashMap<>();
        } catch (IOException ex) {
            throw new DbException("Can't read the db file!");
        }

        return map;
    }

    public String readAt(long pos) {
        CRC32 crc = new CRC32();
        try (FileChannel channel = FileChannel.open(mainFilePath)) {
            // we gonna read the lengths first
            ByteBuffer header = readFully(channel, pos, 13);
            byte action = header.get();
            checkAction(action);
            if (action != WRITE_ACTION) throw new DbException("Wrong position!");

            int keyLength = header.getInt();
            int valueLength = header.getInt();
            int savedA = header.getInt();

            crc.update(header.array(), 0, 9);

            if ((int) crc.getValue() != savedA) throw new DbException("Data is corrupted!");

            crc.reset();
            // read data
            ByteBuffer data = readFully(channel, pos + 13, keyLength + valueLength + 4);
            crc.update(data.array(), 0, keyLength + valueLength);

            byte[] keyData = new byte[keyLength];
            byte[] valueData = new byte[valueLength];

            data.get(keyData);
            data.get(valueData);
            int savedB = data.getInt();

            if ((int) crc.getValue() != savedB) throw new DbException("Data is corrupted!");

            return new String(valueData, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new DbException("Something went wrong while reading the value at that position!");
        }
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

    private ByteBuffer readFully(FileChannel ch, long pos, int size) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(size);
        while (buf.hasRemaining()) {
            int n = ch.read(buf, pos + buf.position());
            if (n < 0) throw new EOFException();
        }

        return buf.flip();
    }

    /**
     * Main writer for both writing and deleting actions.
     * New format: [action][keyLength][valueLength][crc1] [keyData][valueData][crc2]
     */
    private long append(String key, String value, byte action) {
        checkAction(action);
        long before = -1;
        CRC32 crc = new CRC32();
        try (FileOutputStream fos = new FileOutputStream(mainFilePath.toString(), true);
            CheckedOutputStream cos = new CheckedOutputStream(new BufferedOutputStream(fos), crc);
            DataOutputStream out = new DataOutputStream(cos)) {

            before = fos.getChannel().size();

            byte[] keyData = key.getBytes(StandardCharsets.UTF_8);
            byte[] valueData = action == DELETE_ACTION ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);

            writeRecord(out, crc, keyData, valueData, action);
            out.flush();
            fos.getFD().sync();

            return before;
        } catch (IOException ex) {
            if (before >= 0) {
                try (FileChannel channel = FileChannel.open(mainFilePath, WRITE)) {
                    channel.truncate(before);
                } catch (IOException e) {
                    throw new DbException("Something went wrong while truncating the file!");
                }
            }
            throw new DbException("Something went wrong while writing to the file!");
        }
    }

    private void writeRecord(DataOutputStream out, CRC32 crc, byte[] key,
                             byte[] value, byte action) throws IOException {
        crc.reset();

        // we write the action first
        out.writeByte(action);

        // writing the length of both key and value (for delete, it is just a zero)
        out.writeInt(key.length);
        out.writeInt(value.length);
        out.writeInt((int) crc.getValue());

        // forget everything til now
        crc.reset();

        // writing the data itself of both key and value (for delete, we write key only)
        out.write(key);
        out.write(value);

        out.writeInt((int) crc.getValue());
    }

    public Map<String, Long> compact(Map<String, Long> currentData) {
        CRC32 crc = new CRC32();
        try (FileOutputStream fos = new FileOutputStream(tmpFilePath.toString());
             CheckedOutputStream cos = new CheckedOutputStream(new BufferedOutputStream(fos), crc);
             DataOutputStream out = new DataOutputStream(cos)) {

            for (String key: currentData.keySet()) {
                writeRecord(out, crc, key.getBytes(StandardCharsets.UTF_8),
                        readAt(currentData.get(key)).getBytes(StandardCharsets.UTF_8), WRITE_ACTION);
            }

            out.flush();
            fos.getFD().sync();
        } catch (IOException ex) {
            throw new DbException("Something went wrong while compacting!");
        }

        Log tmp = new Log(tmpFilePath.toString());
        Map<String, Long> fresh = tmp.readAll();

        if (!fresh.keySet().equals(currentData.keySet())) {
            throw new DbException("Compaction failed!");
        }

        for (String key: fresh.keySet()) {
            String newValue = tmp.readAt(fresh.get(key));
            String oldValue = readAt(currentData.get(key));
            if (!newValue.equals(oldValue)) throw new DbException("Compaction failed!");
        }

        try {
            Files.move(tmpFilePath, mainFilePath, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            throw new DbException("Something went wrong while compaction!");
        }

        return fresh;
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
}
