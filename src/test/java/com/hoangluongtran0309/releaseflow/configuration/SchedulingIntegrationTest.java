package com.hoangluongtran0309.releaseflow.configuration;

import com.hoangluongtran0309.releaseflow.support.PostgreSqlIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulingIntegrationTest extends PostgreSqlIntegrationTest {

    @Autowired
    private ScheduledAnnotationBeanPostProcessor scheduledTasks;

    @Autowired
    private ThreadPoolTaskScheduler taskScheduler;

    @Test
    void everyScheduledWorkerHasAThreadOfItsOwn() {
        // A worker drains its queue on its scheduling thread, so a worker without a thread of
        // its own waits for whichever one is busy: one held job used to stall them all.
        assertThat(scheduledTasks.getScheduledTasks()).isNotEmpty();
        assertThat(taskScheduler.getScheduledThreadPoolExecutor().getCorePoolSize())
                .isGreaterThanOrEqualTo(scheduledTasks.getScheduledTasks().size());
    }
}
