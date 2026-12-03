package xyz.mcutils.backend.job.impl;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.service.RefreshCheckLog;

import java.lang.reflect.Parameter;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class RefreshCheckFlushJobTest {
    @Test
    void triggerFollowsTheConfiguredInterval() {
        RefreshCheckFlushJob job = new RefreshCheckFlushJob(mock(RefreshCheckLog.class), Duration.ofSeconds(45));

        assertEquals(new JobTrigger.Periodic(Duration.ofSeconds(45), Duration.ofSeconds(45)), job.trigger());
    }

    @Test
    void intervalIsBoundToTheDocumentedPropertyWithA30SecondDefault() {
        Parameter interval = RefreshCheckFlushJob.class.getConstructors()[0].getParameters()[1];

        assertEquals("${mc-utils.player-refresh.check-log.flush-interval:30s}", interval.getAnnotation(Value.class).value());
    }
}
