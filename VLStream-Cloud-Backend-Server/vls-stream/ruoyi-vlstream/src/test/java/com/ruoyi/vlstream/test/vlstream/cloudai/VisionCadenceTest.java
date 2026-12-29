/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.cloudai;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
class VisionCadenceTest {
    private final VisionCadence.Pools registry = new VisionCadence.Pools();
    private final VisionCadence.Pool pool = registry.join("builtin");

    @Test void fastStreamsRespectCostAndMeasuredContentionReducesRequestRate() {
        VisionCadence local = new VisionCadence(true);
        VisionCadence external = new VisionCadence(false);
        assertEquals(1500, local.after(650, pool));
        assertEquals(2500, external.after(650, pool));
        assertEquals(3000, local.after(2400, pool));
        assertEquals(5000, local.after(4000, pool));
        assertEquals(2500, external.after(800, pool));
        assertEquals(5000, external.after(4000, pool));
    }

    @Test void overloadIsBoundedAndRecoveryIsGradual() {
        VisionCadence local = new VisionCadence(true);
        assertEquals(7000, local.after(60000, pool));
        int previous = local.after(500, pool);
        assertTrue(previous > 5000 && previous < 7000);
        for (int i = 0; i < 25; i++) {
            int interval = local.after(600, pool);
            assertTrue(interval >= 1500 && interval <= previous);
            previous = interval;
        }
        assertEquals(1500, previous);
        assertEquals(3750, local.after(3000, pool));
    }

    @Test void manualTargetsSlowDownUnderPressureAndRecoverToTheChosenValue() {
        VisionCadence quick = new VisionCadence(false, 1000);
        VisionCadence slow = new VisionCadence(false, 4500);
        assertEquals(1000, quick.after(450, pool));
        assertEquals(4500, slow.after(1000, pool));
        assertEquals(5000, quick.after(4000, pool));
        for (int i = 0; i < 30; i++) quick.after(450, pool);
        assertEquals(1000, quick.after(450, pool));
        assertEquals(7000, new VisionCadence(true, 7000).after(100, pool));
        assertThrows(IllegalArgumentException.class, () -> new VisionCadence(true, 999));
        assertThrows(IllegalArgumentException.class, () -> new VisionCadence(false, 7001));
    }

    @Test void eightStreamsShareTheModelWithHeadroomAndLeaveNoStaleCapacity() {
        VisionCadence stream = new VisionCadence(true);
        for (int i = 1; i < 8; i++) assertSame(pool, registry.join("builtin"));
        pool.sample(1100);
        assertEquals(5500, stream.after(1100, pool));
        assertEquals(2500, new VisionCadence(false).after(1100, registry.join("other")));
        for (int i = 1; i < 8; i++) registry.leave("builtin");
        assertTrue(stream.after(1100, pool) < 5500);
        registry.leave("builtin");
        assertNotSame(pool, registry.join("builtin"));
    }
}
