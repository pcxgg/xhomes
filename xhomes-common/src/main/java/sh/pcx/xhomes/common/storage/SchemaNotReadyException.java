package sh.pcx.xhomes.common.storage;

/**
 * The database is reachable but does not (yet) hold a schema this build can read. Thrown to
 * read-only clients (a proxy), which never create or migrate tables themselves, so they can
 * wait for a server to do it instead of failing.
 */
public class SchemaNotReadyException extends StorageException {

    private static final long serialVersionUID = 1L;

    public SchemaNotReadyException(String message) {
        super(message);
    }
}
