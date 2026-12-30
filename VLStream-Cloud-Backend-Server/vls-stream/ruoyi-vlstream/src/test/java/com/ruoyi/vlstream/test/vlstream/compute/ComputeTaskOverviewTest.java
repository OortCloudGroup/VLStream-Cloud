package com.ruoyi.vlstream.test.vlstream.compute;

import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;
import static com.ruoyi.vlstream.test.vlstream.compute.ComputeTaskOverview.*;

@Tag("dev")
class ComputeTaskOverviewTest {
    private Row row(String kind, String id, String state) {
        Row row = new Row();
        row.setKind(kind);
        row.setId(id);
        row.setCameraName("西门");
        row.setExecutionState(state);
        row.setTaskName("训练轮次");
        row.setCreateTime("2026-12-01 17:05:03");
        row.setCanOpen(true);
        return row;
    }

    @Test void countsAssignmentsNotRestartsOrOtherModesAndNeverGrantsRemoteControl() {
        Workload w = new Workload("local:multi");
        String gpu = "gpu:-9007199254740993";
        w.add(gpu,"GPU 1",row("TRAINING","T1","COMPLETED"),"production");
        w.add(gpu,"GPU 1",row("INFERENCE","C1","RUNNING"),"local:multi");
        w.add(gpu,"GPU 1",row("INFERENCE","C1","RUNNING"),"local:multi");
        w.add(gpu,"GPU 1",row("INFERENCE","C2","QUEUED"),"production:multi");
        w.add(gpu,"GPU 1",row("INFERENCE","C3","RUNNING"),"production:single");
        w.add(null,"",row("TRAINING","T2","PENDING"),"local:multi");
        w.add("gpu:2","GPU 2",row("TRAINING","T3","STOPPED"),null);
        Filter f = new Filter();
        f.check();
        Page initial = w.page(f,true,true);
        assertEquals(2, initial.getServers().size());
        assertEquals(gpu, initial.getServerId());
        assertEquals(3, initial.getTotal());
        assertEquals(1, initial.getCounts().getTraining());
        assertEquals(2, initial.getCounts().getInference());
        assertEquals(1, initial.getCounts().getRunning());
        assertEquals(1, initial.getCounts().getQueued());
        for (Row task : initial.getRecords()) {
            assertEquals(task.getId().equals("C1"), task.isCanOpen());
            assertEquals(!task.getId().equals("C1"), task.isRemote());
        }
        f.setKind("INFERENCE");
        f.setName(" 西门 ");
        f.setSize(1);
        f.setCurrent(10);
        f.check();
        Page match = w.page(f,false,true);
        assertEquals(2, match.getTotal());
        assertEquals(2, match.getCurrent());
        assertEquals(1, match.getRecords().size());
        assertEquals(3, match.getCounts().getTotal());
        f.setState("RUNNING");
        assertEquals(1, w.page(f,false,true).getTotal());
        f.setStart("2026-12-01 17:05:04");
        f.check();
        assertEquals(0, w.page(f,false,true).getTotal());
        Filter other = new Filter();
        other.setServerId("gpu:2");
        other.check();
        Page legacy = w.page(other,false,false);
        assertEquals(1, legacy.getTotal());
        assertFalse(legacy.getRecords().get(0).isCanOpen());
        other.setServerId("gpu:95");
        assertTrue(w.page(other,false,false).getRecords().isEmpty());
    }

    private ComputeMarketService.Resource offer(String id, String name) {
        ComputeMarketService.Resource offer = new ComputeMarketService.Resource();
        offer.setId(id);
        offer.setName(name);
        offer.setGpuModel("P100");
        offer.setBillingType("FREE");
        offer.setSchedulingMode("SHARED_GPU_QUEUE");
        return offer;
    }

    @Test void aPublishedServerWithNoAssignmentsIsSelectableAndNeverCreatesATask() {
        Workload w = new Workload("local:multi");
        w.add("gpu:-99", "Free 2", row("TRAINING", "T1", "COMPLETED"), "other:multi");
        w.add("gpu:-99", "Free 2", row("INFERENCE", "F1", "DISABLED"), "other:multi");
        w.add("legacy:6", "Old", row("TRAINING", "T2", "COMPLETED"), null);
        w.includePublicOffers(Arrays.asList(offer("public-0", "Free 1"), offer("public-1", "Free 2")));
        Filter f = new Filter();
        Page page = w.page(f, true, false);
        assertEquals(3, page.getServers().size());
        assertEquals("gpu:-99", page.getServerId());
        assertEquals(2, page.getTotal());
        Server first = page.getServers().stream().filter(s -> s.getServerName().equals("Free 1")).findFirst().get();
        assertTrue(first.getServerId().startsWith("market:"));
        f.setServerId(first.getServerId());
        f.setKind("INFERENCE");
        f.check();
        Page empty = w.page(f, true, false);
        assertEquals(first.getServerId(), empty.getServerId());
        assertEquals(0, empty.getTotal());
        assertEquals(0, empty.getCounts().getRunning());
        assertEquals(0, empty.getCounts().getTraining());
        assertEquals(0, empty.getCounts().getInference());
        assertTrue(empty.getRecords().isEmpty());

        Workload refreshed = new Workload("local:multi");
        refreshed.includePublicOffers(Arrays.asList(offer("public-0", "Free 2"), offer("public-1", "Free 1")));
        assertEquals("Free 1", refreshed.page(f, false, false).getCounts().getServerName());
        Workload assigned = new Workload("local:multi");
        assigned.add("gpu:-173", "Free 1", row("INFERENCE", "F2", "RUNNING"), "other:multi");
        assigned.includePublicOffers(Collections.singletonList(offer("public-1", "Free 1")));
        Page now = assigned.page(f, false, true);
        assertEquals(1, now.getServers().size());
        assertEquals("gpu:-173", now.getServerId());
        assertEquals(1, now.getCounts().getRunning());
        assertFalse(now.getRecords().get(0).isCanOpen());
    }

    @Test void duplicateNamesNeverMergePrivateLegacyOrAmbiguousAssignments() {
        Workload w = new Workload("local:multi");
        w.register("gpu:12", "Shared name");
        w.add("legacy:1", "Shared name", row("TRAINING", "t", "COMPLETED"), null);
        w.add("gpu:-1", "Twin", row("INFERENCE", "a", "RUNNING"), "local:multi");
        w.add("gpu:-2", "Twin", row("INFERENCE", "b", "RUNNING"), "other:multi");
        w.includePublicOffers(Arrays.asList(offer("public-0", "Shared name"), offer("public-1", "Twin")));
        Page p = w.page(new Filter(), false, false);
        assertEquals(6, p.getServers().size());
        assertEquals(3, p.getServers().stream().mapToInt(Server::getTotal).sum());
        assertEquals(2, p.getServers().stream().filter(s -> s.getServerId().startsWith("market:")).count());
        assertEquals(1, p.getTotal());
    }

    @Test void emptyLocalServerListRetainsHistoryAndUsesCurrentNameForExistingIds() {
        Workload w = new Workload("local:single");
        w.register("gpu:-200", "Now");
        w.register("gpu:321", "Mine");
        w.add("gpu:-200", "Old", row("TRAINING", "t", "COMPLETED"), "local:single");
        w.add("gpu:72", "Retired", row("TRAINING", "u", "COMPLETED"), null);
        w.add("gpu:111", "From other mode", row("INFERENCE", "v", "RUNNING"), "remote:multi");
        Filter f = new Filter();
        f.setServerId("gpu:321");
        Page page = w.page(f, true, true);
        assertEquals(3, page.getServers().size());
        assertEquals("Mine", page.getCounts().getServerName());
        assertTrue(page.getRecords().isEmpty());
        f.setServerId("gpu:-200");
        assertEquals("Now", w.page(f, true, true).getCounts().getServerName());
        f.setServerId("gpu:72");
        assertEquals("Retired", w.page(f, true, true).getCounts().getServerName());
    }

    @Test void rejectsInvalidTimePagingAndServerIdentifiers() {
        Filter f = new Filter();
        f.setServerId("abc");
        assertThrows(ServiceException.class, f::check);
        f.setServerId("public-1");
        assertThrows(ServiceException.class, f::check);
        f.setServerId("market:abcd");
        assertThrows(ServiceException.class, f::check);
        f.setServerId("gpu:1");
        f.setStart("2026-02-30 12:01:01");
        assertThrows(ServiceException.class, f::check);
        f.setStart("2026-02-03 12:01:02");
        f.setEnd("2026-02-03 12:01:01");
        assertThrows(ServiceException.class, f::check);
        f.setStart(null);
        f.setSize(101);
        assertThrows(ServiceException.class, f::check);
        f.setSize(10);
        f.setKind("all");
        assertThrows(ServiceException.class, f::check);
    }

    @Test void awaitingArchiveDoesNotLookLikeAnUnassignedTrainingJob() {
        assertEquals("ARCHIVING", normalize("ARCHIVE_PENDING"));
        assertEquals("ARCHIVING", normalize("ARCHIVING"));
        assertEquals("RUNNING", normalize("training"));
    }

    @Test void inactiveSiblingCannotAppearRunningOnABusyServer() {
        assertEquals("DISABLED", inferenceState(false,false,false,true,"RUNNING"));
        assertEquals("STOPPING", inferenceState(false,true,true,false,"RUNNING"));
        assertEquals("STOPPING", inferenceState(true,true,false,false,"RUNNING"));
        assertEquals("QUEUED", inferenceState(true,false,false,true,"RUNNING"));
        assertEquals("QUEUED", inferenceState(true,false,false,false,"FAILED"));
        assertEquals("RUNNING", inferenceState(true,true,false,true,"RUNNING"));
        assertEquals("FAILED", inferenceState(true,true,false,true,"FAILED"));
    }
}
