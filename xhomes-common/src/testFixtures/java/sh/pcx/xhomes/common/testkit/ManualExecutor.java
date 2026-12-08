package sh.pcx.xhomes.common.testkit;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;

/**
 * Test kit: a storage thread that runs only when the test says so. Hand it to the service as
 * its executor; {@link #runAll()} runs what was queued, including work queued meanwhile, on the
 * test's thread.
 */
public final class ManualExecutor implements Executor {

    private final Queue<Runnable> queued = new ArrayDeque<>();

    @Override
    public synchronized void execute(Runnable task) {
        queued.add(task);
    }

    /** Runs every queued task, and every task they queue, in order. */
    public void runAll() {
        Runnable next;
        while ((next = poll()) != null) {
            next.run();
        }
    }

    public synchronized int size() {
        return queued.size();
    }

    private synchronized Runnable poll() {
        return queued.poll();
    }
}
