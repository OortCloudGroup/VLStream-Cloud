package com.ruoyi.vlstream.test.vlstream.cloudai;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.*;
import org.slf4j.LoggerFactory;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class ExecutionScopeWatchTest {
    private final Logger logger = (Logger) LoggerFactory.getLogger(ExecutionScopeWatch.class);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private final AtomicLong now = new AtomicLong(1000000);
    private final ExecutionScopeWatch watch = new ExecutionScopeWatch("loop", 60000, now::get);
    private Level previousLevel;
    private boolean unassigned;

    @BeforeEach void capture() {
        previousLevel = logger.getLevel(); logger.setLevel(Level.DEBUG); events.start(); logger.addAppender(events);
    }
    @AfterEach void release() { logger.detachAppender(events); events.stop(); logger.setLevel(previousLevel); }

    private String lookup() { if (unassigned) throw new ServiceException("云端检测执行环境标识未配置"); return "vm:single"; }
    private long count(Level level) { return events.list.stream().filter(event -> event.getLevel() == level).count(); }

    @Test void assignedScopePassesThroughWithoutLogging() {
        assertEquals("vm:single", watch.scope(this::lookup));
        assertEquals(0, events.list.size());
    }

    @Test void ticksBeforeTheEnvironmentIsAssignedWaitQuietly() {
        unassigned = true;
        assertNull(watch.scope(this::lookup));
        now.addAndGet(59000);
        assertNull(watch.scope(this::lookup));
        assertEquals(0, count(Level.WARN)); assertEquals(0, count(Level.ERROR));
    }

    @Test void anEnvironmentThatStaysMissingIsReportedOnceWithItsReason() {
        unassigned = true;
        assertNull(watch.scope(this::lookup));
        now.addAndGet(60000);
        assertNull(watch.scope(this::lookup));
        now.addAndGet(60000);
        assertNull(watch.scope(this::lookup));
        assertEquals(1, count(Level.WARN));
        assertEquals(0, count(Level.ERROR));
        assertTrue(events.list.get(events.list.size() - 1).getFormattedMessage().contains("云端检测执行环境标识未配置"));
    }

    @Test void aGapAfterRecoveryGetsItsOwnGracePeriod() {
        unassigned = true;
        assertNull(watch.scope(this::lookup));
        unassigned = false;
        assertEquals("vm:single", watch.scope(this::lookup));
        unassigned = true;
        now.addAndGet(60000);
        assertNull(watch.scope(this::lookup));
        now.addAndGet(59000);
        assertNull(watch.scope(this::lookup));
        assertEquals(0, count(Level.WARN));
    }
}
