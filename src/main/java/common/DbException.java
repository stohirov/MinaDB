package common;

/**
 * Generic DB Exception
 * @author Sukhrob Tokhirov
 */
public class DbException extends RuntimeException {
    private static final long serialVersionId = 1L;

    public DbException(String message) {
        super(message);
    }
}
