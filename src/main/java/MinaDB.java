import common.DbException;
import common.Log;

import java.util.Arrays;
import java.util.Map;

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
    private Map<String, String> inMemory;

    public MinaDB() {
        filePath = System.getenv("DB_FILE_PATH");

        if (filePath == null) {
            throw new DbException("File path for db is not set!");
        }

        log = new Log(filePath);
        inMemory = log.readAll();
    }

    public String getValue(String key) {
        return inMemory.get(key);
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

                if (db.getValue(args[1]) != null) {
                    System.out.println("Your data: " + db.inMemory.get(args[1]));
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

                db.delete(args[1]);
                System.out.println("It got deleted from the db!");
            }
            case "compact" -> {
                boolean compact = db.log.compact(db.inMemory);
                if (compact) System.out.println("File has been compacted!");
            }
//            case "close" -> {
//            Imma postpone this one as well
//            }
            default -> {
                System.out.println("This arguement does not exist!");
            }
        }
    }

    private void delete(String key) {
        boolean deleted = log.deleteFromFile(key);
        if (deleted) inMemory.remove(key);
    }

    private void put(String key, String value) {
        boolean writeToFile = log.writeToFile(key, value);
        if (writeToFile) inMemory.put(key, value);
    }
}
