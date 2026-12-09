package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.ruoyi.common.exception.ServiceException;
import lombok.extern.slf4j.Slf4j;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Gate for background loops that need the cloud execution scope. The catalog service assigns the
 * execution environment shortly after startup, so the first ticks run before it exists: they wait
 * quietly instead of surfacing an error. An environment that stays missing is reported once.
 */
@Slf4j
final class ExecutionScopeWatch {
    private final String loop;
    private final long graceMillis;
    private final LongSupplier clock;
    private long missingSince;
    private boolean reported;

    ExecutionScopeWatch(String loop, long graceMillis) { this(loop, graceMillis, System::currentTimeMillis); }

    ExecutionScopeWatch(String loop, long graceMillis, LongSupplier clock) {
        this.loop = loop;
        this.graceMillis = graceMillis;
        this.clock = clock;
    }

    /** @return the execution scope, or null while it is still unassigned; callers skip that tick. */
    String scope(Supplier<String> lookup) {
        String scope;
        try {
            scope = lookup.get();
        } catch (ServiceException unassigned) {
            long now = clock.getAsLong();
            if (missingSince == 0) {
                missingSince = now;
                log.debug("{} waits for the cloud execution environment: {}", loop, unassigned.getMessage());
            } else if (!reported && now - missingSince >= graceMillis) {
                reported = true;
                log.warn("{} keeps being skipped because the cloud execution environment is unassigned ({}s): {}",
                    loop, (now - missingSince) / 1000, unassigned.getMessage());
            }
            return null;
        }
        missingSince = 0;
        reported = false;
        return scope;
    }
}
