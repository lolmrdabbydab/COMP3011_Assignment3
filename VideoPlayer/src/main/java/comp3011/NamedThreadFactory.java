/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Creates the player's background threads for its executors: named (visible in {@code jstack} and stack traces),
 * daemon (never keep the JVM alive after the window closes) and at a chosen priority.
 *
 * <p>Every background thread in the player is owned by an executor built with this factory, so each thread has an
 * owner responsible for shutting it down. Thread-safe: the counter is atomic.
 */
public final class NamedThreadFactory implements ThreadFactory {

    // -= Variables =-
    private final String namePrefix;
    private final int priority;
    private final AtomicInteger nextNumber = new AtomicInteger(1);

    // -= Constructors =-
    /**
     * Creates a factory for normal-priority threads.
     *
     * @param namePrefix thread names become {@code namePrefix-1}, {@code namePrefix-2}, ...
     */
    public NamedThreadFactory(String namePrefix) {
        this(namePrefix, Thread.NORM_PRIORITY);
    }

    /**
     * Creates a factory for threads at a given priority.
     *
     * @param namePrefix thread names become {@code namePrefix-1}, {@code namePrefix-2}, ...
     * @param priority   {@link Thread#MIN_PRIORITY} to {@link Thread#MAX_PRIORITY}
     */
    public NamedThreadFactory(String namePrefix, int priority) {
        this.namePrefix = namePrefix;
        this.priority = priority;
    }

    // -= Functions =-
    @Override
    public Thread newThread(Runnable task) {
        return Thread.ofPlatform()
                .name(namePrefix + "-" + nextNumber.getAndIncrement())
                .daemon(true)
                .priority(priority)
                .unstarted(task);
    }
}
