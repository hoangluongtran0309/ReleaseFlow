package com.hoangluongtran0309.releaseflow.change;

import org.springframework.context.ApplicationContext;

/** Lets a test in another package take the change worker's next job, as its schedule does. */
public final class ChangeWorker {

    private ChangeWorker() {
    }

    public static boolean processOne(ApplicationContext context) {
        return context.getBean(ChangeProcessingWorker.class).processOne();
    }
}
