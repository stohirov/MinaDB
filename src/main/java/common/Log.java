package common;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static java.nio.file.StandardOpenOption.*;

public class Log {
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
                if (left < 4) break;
                int keyLength = in.readInt();
                left -= 4;

                if (keyLength < 0 || keyLength > left) break;
                byte[] keyData = new byte[keyLength];
                in.readFully(keyData);
                left -= keyLength;

                if (left < 4) break;
                int valueLength = in.readInt();
                left -= 4;

                if (valueLength < 0 || valueLength > left) break;
                byte[] valueData = new byte[valueLength];
                in.readFully(valueData);
                left -= valueLength;

                res.put(new String(keyData, StandardCharsets.UTF_8),
                        new String(valueData, StandardCharsets.UTF_8));

                pos += 4 + valueLength + 4 + keyLength;
            }

            try (FileChannel ch = FileChannel.open(Path.of(filePath), WRITE)) {
                ch.truncate(pos);
            }

        } catch (IOException ex) {
            return new HashMap<>();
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
        return true;
    }

}
