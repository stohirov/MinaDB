package common;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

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
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(filePath)))) {

            long size = Files.size(Path.of(filePath));
            int pos = 0;
            long left = size - pos;

            while (pos < size) {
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

                if (keyLength < 0 || keyLength > left) break;
                byte[] keyData = new byte[keyLength];
                in.readFully(keyData);
                left -= keyLength;

                if (action == DELETE_ACTION) {
                    res.remove(new String(keyData, StandardCharsets.UTF_8));
                    pos += 1 + 4 + keyLength;
                    continue;
                }

                if (left < 4) break;
                int valueLength = in.readInt();
                left -= 4;

                if (valueLength < 0 || valueLength > left) break;
                byte[] valueData = new byte[valueLength];
                in.readFully(valueData);
                left -= valueLength;

                String key = new String(keyData, StandardCharsets.UTF_8);
                String value = new String(valueData, StandardCharsets.UTF_8);

                res.put(key, value);

                pos += 1 + 4 + valueLength + 4 + keyLength;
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
        Path file = Path.of(filePath);
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(Files.newOutputStream(file, CREATE, APPEND)))) {
            byte[] keyData = key.getBytes(StandardCharsets.UTF_8);
            byte[] valueData = value.getBytes(StandardCharsets.UTF_8);

            out.writeByte(WRITE_ACTION);

            out.writeInt(keyData.length);
            out.write(keyData);

            out.writeInt(valueData.length);
            out.write(valueData);
            return true;
        } catch (IOException ex) {
            System.out.println("Something went wrong while saving the value in the file!");
            return false;
        }
    }

    public boolean deleteFromFile(String key) {
        Path file = Path.of(filePath);
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(Files.newOutputStream(file, CREATE, APPEND)))) {
            byte[] keyData = key.getBytes(StandardCharsets.UTF_8);

            out.writeByte(DELETE_ACTION);

            out.writeInt(keyData.length);
            out.write(keyData);
            return true;
        } catch (IOException ex) {
            System.out.println("Something went wrong while saving the value in the file!");
            return false;
        }
    }

}
