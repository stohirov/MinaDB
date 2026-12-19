import common.DbException;
import common.Log;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Just a db class for now
 * @author Sukhrob Tokhirov
 */
public class MinaDB {

    /**
     * File path to write and read from
     */
    private final String filePath;

    /**
     * Log for write and read from files
     */
    private final Log log;

    /**
     * Just a map to store things inMemory db
     */
    private Map<String, Long> inMemory;

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private boolean closed;

    public MinaDB() {
        filePath = System.getenv("DB_FILE_PATH");

        if (filePath == null) {
            throw new DbException("File path for db is not set!");
        }

        log = new Log(filePath);
        inMemory = log.readAll();
    }

    public String getValue(String key) {
        lock.readLock().lock();
        try {
            if (closed) throw new DbException("DB is closed!");
            Long pos = inMemory.get(key);
            return pos == null ? null : log.readAt(pos);
        } finally {
            lock.readLock().unlock();
        }
    }

    static void main(String[] args) throws DbException {
        if (args.length == 0) {
            System.out.println("Please provide action you wanna make!");
            return;
        }

        MinaDB db = new MinaDB();
        switch (args[0]) {
            case "put" -> {
                if (args.length < 3) {
                    System.out.println("Please provide both key and a value to store something");
                    return;
                }

                String key = args[1];
                String value = String.join(" ", Arrays.copyOfRange(args, 2, args.length));

                db.put(key, value);
            }
            case "get" -> {
                if (args.length < 2) {
                    System.out.println("Please provide a key you wanna check!");
                    return;
                }

                String value = db.getValue(args[1]);

                if (!Objects.equals(value, null)) {
                    System.out.println("Your data: " + value);
                } else {
                    System.out.println("Nothing to show!");
                }
            }
//            case "open" -> {
//            Imma postpone this shit
//            }
            case "delete" -> {
                if (args.length < 2) {
                    System.out.println("Please provide a key you wanna delete!");
                    return;
                }

                boolean delete = db.delete(args[1]);
                if (delete) System.out.println("It got deleted from the db!");
            }
            case "compact" -> {
                db.compact();
                System.out.println("File has been compacted!");
            }
            case "close" -> {
                db.close();
                System.out.println("Channel closed!");
            }
            default -> {
                System.out.println("This arguement does not exist!");
            }
        }
    }

    public void close() {
        lock.writeLock().lock();
        try {
            if (closed) return;
            closed = true;
            log.close();
        } catch (IOException ex) {
            throw new DbException("Something went wrong while closing the channel!");
        } finally {
            lock.writeLock().unlock();
        }
    }

    public void compact() {
        lock.writeLock().lock();
        try {
            if (closed) throw new DbException("DB is closed!");
            inMemory = log.compact(inMemory);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public boolean delete(String key) {
        lock.writeLock().lock();
        try {
            if (!inMemory.containsKey(key)) {
                System.out.println("Value with this key doesn't exist!");
                return false;
            }
            if (closed) throw new DbException("DB is closed!");
            long pos = log.deleteFromFile(key);
            if (pos >= 0) inMemory.remove(key);
            return true;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public void put(String key, String value) {
        lock.writeLock().lock();
        try {
            if (closed) throw new DbException("DB is closed!");
            long pos = log.writeToFile(key, value);
            if (pos >= 0) inMemory.put(key, pos);
        } finally {
            lock.writeLock().unlock();
        }
    }
}
