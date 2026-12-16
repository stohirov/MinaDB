package common;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

import static java.nio.file.StandardOpenOption.*;

public class Log {
    private static final byte DELETE_ACTION = 1;
    private static final byte WRITE_ACTION = 2;

    private final String filePath;

    public Log(String filePath) {
        this.filePath = filePath;
    }

    public Map<String, String> readFromFile() {
        Map<String, String> res = new HashMap<>();
        CRC32 crc = new CRC32();
        try (var fis = Files.newInputStream(Path.of(filePath));
             CheckedInputStream cis = new CheckedInputStream(new BufferedInputStream(fis), crc);
             DataInputStream in = new DataInputStream(cis)) {
            long size = Files.size(Path.of(filePath));
            int pos = 0;
            long left = size - pos;

            while (pos < size) {
                crc.reset();
                if (left < 1) break;
                byte action = in.readByte();
                // check if file was touched or not
                if (action != DELETE_ACTION && action != WRITE_ACTION) {
                    throw new DbException("File is corrupted!");
                }

                left -= 1;

                if (left < 4) break;
                int keyLength = in.readInt();
                left -= 4;

                if (keyLength < 0) throw new DbException("Data is corrupted!");
                if (keyLength > left) break;

                byte[] keyData = new byte[keyLength];
                in.readFully(keyData);
                left -= keyLength;

                if (action == DELETE_ACTION) {
                    if (left < 4) break;
                    int actual = (int) crc.getValue();
                    int saved = in.readInt();
                    if (actual != saved) throw new DbException("Data is corrupted!");
                    left -= 4;

                    res.remove(new String(keyData, StandardCharsets.UTF_8));
                    pos += 1 + 4 + keyLength + 4;
                    continue;
                }

                if (left < 4) break;
                int valueLength = in.readInt();
                left -= 4;

                if (valueLength < 0) throw new DbException("Data is corrupted!");
                if (valueLength > left) break;
                byte[] valueData = new byte[valueLength];
                in.readFully(valueData);
                left -= valueLength;

                if (left < 4) break;
                int actual = (int) crc.getValue();
                int saved = in.readInt();
                if (actual != saved) throw new DbException("Data is corrupted!");
                left -= 4;

                String key = new String(keyData, StandardCharsets.UTF_8);
                String value = new String(valueData, StandardCharsets.UTF_8);

                res.put(key, value);

                pos += 1 + 4 + valueLength + 4 + keyLength + 4; // action + length + data + length + data + checksum;
            }

            if (pos < size) {
                try (FileChannel ch = FileChannel.open(Path.of(filePath), WRITE)) {
                    ch.truncate(pos);
                }
            }
        } catch (NoSuchFileException ex) {
            return new HashMap<>();
        } catch (IOException ex) {
            throw new DbException("Can't read the db file!");
        }

        return res;
    }

    public boolean writeToFile(String key, String value) {
        // writing into file
        CRC32 crc = new CRC32();
        try (FileOutputStream fos = new FileOutputStream(filePath, true);
             CheckedOutputStream cos = new CheckedOutputStream(new BufferedOutputStream(fos), crc);
             DataOutputStream out = new DataOutputStream(cos)) {
            byte[] keyData = key.getBytes(StandardCharsets.UTF_8);
            byte[] valueData = value.getBytes(StandardCharsets.UTF_8);

            out.writeByte(WRITE_ACTION);

            out.writeInt(keyData.length);
            out.write(keyData);

            out.writeInt(valueData.length);
            out.write(valueData);

            out.writeInt((int) crc.getValue());
            return true;
        } catch (IOException ex) {
            System.out.println("Something went wrong while saving the value in the file!");
            return false;
        }
    }

    public boolean deleteFromFile(String key) {
        CRC32 crc = new CRC32();
        try (FileOutputStream fos = new FileOutputStream(filePath, true);
            CheckedOutputStream cos = new CheckedOutputStream(new BufferedOutputStream(fos), crc);
            DataOutputStream out = new DataOutputStream(cos)) {
            byte[] keyData = key.getBytes(StandardCharsets.UTF_8);

            out.writeByte(DELETE_ACTION);

            out.writeInt(keyData.length);
            out.write(keyData);

            out.writeInt((int) crc.getValue());
            return true;
        } catch (IOException ex) {
            System.out.println("Something went wrong while saving the value in the file!");
            return false;
        }
    }

}
