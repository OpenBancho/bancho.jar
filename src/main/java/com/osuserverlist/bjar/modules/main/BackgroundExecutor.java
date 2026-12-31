package com.osuserverlist.bjar.modules.main;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Says when a task fails. Java keeps that to itself, and a repeated task then silently never runs again. */
public class BackgroundExecutor extends ScheduledThreadPoolExecutor {

    private static final Logger logger = LoggerFactory.getLogger(BackgroundExecutor.class);

    public BackgroundExecutor(int threads, String name) {
        super(threads, Thread.ofPlatform().name(name + "-", 1).factory());
        setRemoveOnCancelPolicy(true);
    }

    @Override
    protected void afterExecute(Runnable task, Throwable failure) {
        super.afterExecute(task, failure);

        // A repeated task that is fine is not done.
        if (failure == null && task instanceof Future<?> future && future.isDone()) {
            try {
                future.get();
            } catch (CancellationException e) {
                return;
            } catch (ExecutionException e) {
                failure = e.getCause();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (failure != null) {
            logger.error("A background task failed", failure);
        }
    }
}
