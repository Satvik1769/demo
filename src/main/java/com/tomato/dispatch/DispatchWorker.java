package com.tomato.dispatch;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** Drains the queue on its own threads, never inside an HTTP request. */
@Component
@ConditionalOnProperty(name = "tomato.dispatch.enabled", havingValue = "true")
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);

    private final Dispatcher dispatcher;
    private final ExecutorService pool;
    private final Semaphore idle;
    private final int workers;

    public DispatchWorker(Dispatcher dispatcher, @Value("${tomato.dispatch.workers}") int workers) {
        this.dispatcher = dispatcher;
        this.workers = workers;
        this.pool = Executors.newFixedThreadPool(workers);
        this.idle = new Semaphore(workers);
    }

    @Scheduled(fixedDelayString = "${tomato.dispatch.poll-ms}")
    public void wake() {
        for (int i = 0; i < workers && idle.tryAcquire(); i++) {
            pool.execute(this::drain);
        }
    }

    @TransactionalEventListener
    void onEnqueued(DispatchQueue.Enqueued event) {
        wake();
    }

    private void drain() {
        try {
            while (!Thread.currentThread().isInterrupted() && dispatcher.processNext()) {
                // keep going until no job is due
            }
        } catch (RuntimeException e) {
            // the transaction rolled back, so the job stays queued and is retried
            log.warn("Dispatch attempt failed: {}", e.toString());
        } finally {
            idle.release();
        }
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }
}
