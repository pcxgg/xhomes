package sh.pcx.xhomes.common.service;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The single daemon thread every database call runs on. Being serial is what lets
 * {@link DataService} keep its write queue in order without further locking; being separate
 * from the platform scheduler is what keeps JDBC off the main and region threads.
 */
public final class StorageThread implements Executor {

    private final ScheduledThreadPoolExecutor executor;

    public StorageThread(String name) {
        executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
    }

    /**
     * Queues {@code task}. Any thread.
     *
     * @throws RejectedExecutionException once {@link #stop} has been called
     */
    @Override
    public void execute(Runnable task) {
        executor.execute(task);
    }

    /** Runs {@link DataService#maintenance()} every {@code periodMs} until {@link #stop}. Any thread. */
    public void startMaintenance(DataService service, long periodMs) {
        executor.scheduleWithFixedDelay(service::maintenance, periodMs, periodMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Stops accepting work and waits up to {@code timeoutMs} for the running task. Call
     * {@link DataService#close()} afterwards for the final flush. Call on the thread that
     * disables the plugin.
     *
     * @return false if the thread was still busy when the timeout ran out
     */
    public boolean stop(long timeoutMs) {
        executor.shutdown();
        try {
            return executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
