package sh.pcx.xhomes.common.testkit;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import sh.pcx.xhomes.common.storage.DataStorage;
import sh.pcx.xhomes.common.storage.StorageException;

/**
 * Test kit: a {@link DataStorage} in front of a real one that can be taken down. While
 * {@link #down} is set every call fails as an unreachable database does; while
 * {@link #writesDown} is set only the writes fail (a database that turned read-only). A method
 * counts as a read when its name starts with one of {@link #READS}. Works for whatever
 * operations a plugin adds to the interface.
 */
public final class OutageStorage implements InvocationHandler {

    /** Name prefixes of the methods that only read. */
    public static final Set<String> READS = Set.of("init", "load", "find", "get", "current", "count", "list",
            "is", "has", "close");

    private final DataStorage real;
    private final DataStorage proxy;
    /** Every call fails. */
    public volatile boolean down;
    /** Every write fails. */
    public volatile boolean writesDown;
    /** How many calls reached the real storage. */
    public final AtomicInteger calls = new AtomicInteger();

    private OutageStorage(DataStorage real) {
        this.real = real;
        this.proxy = (DataStorage) Proxy.newProxyInstance(DataStorage.class.getClassLoader(),
                new Class<?>[] {DataStorage.class}, this);
    }

    public static OutageStorage wrap(DataStorage real) {
        return new OutageStorage(real);
    }

    /** The storage to hand to the service. */
    public DataStorage storage() {
        return proxy;
    }

    /** The real storage behind it, never down. */
    public DataStorage real() {
        return real;
    }

    static boolean isRead(String method) {
        return READS.stream().anyMatch(method::startsWith);
    }

    @Override
    public Object invoke(Object self, Method method, Object[] args) throws Throwable {
        if (method.getDeclaringClass() == Object.class) {
            return switch (method.getName()) {
                case "equals" -> self == args[0];
                case "hashCode" -> System.identityHashCode(self);
                default -> "OutageStorage(" + real + ")";
            };
        }
        String name = method.getName();
        if (!name.equals("close")) {
            if (down) {
                throw new StorageException("database down (OutageStorage)");
            }
            if (writesDown && !isRead(name)) {
                throw new StorageException("database read-only (OutageStorage)");
            }
        }
        calls.incrementAndGet();
        try {
            return method.invoke(real, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
