package common;

/**
 * Thrown when deadlock happens.
 * @author Sukhrob Tokhirov
 */
public class DeadlockException extends RuntimeException {
    private static final long serialVersionId = 1L;

    public DeadlockException(String message) {
        super(message);
    }
}
