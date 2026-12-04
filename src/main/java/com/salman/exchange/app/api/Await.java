package com.salman.exchange.app.api;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Waits for a result from the engine thread with a timeout, unwrapping engine exceptions. */
final class Await {

    static final long TIMEOUT_MS = 2_000;

    private Await() {
    }

    static <T> T result(CompletableFuture<T> future) {
        try {
            return future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new EngineBusyException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EngineBusyException();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new IllegalStateException(e.getCause());
        }
    }

    static final class EngineBusyException extends RuntimeException {
        EngineBusyException() {
            super("The matching engine did not respond in time");
        }
    }
}
