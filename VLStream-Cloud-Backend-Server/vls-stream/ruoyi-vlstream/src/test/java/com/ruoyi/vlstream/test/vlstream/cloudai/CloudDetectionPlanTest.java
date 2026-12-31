package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class CloudDetectionPlanTest {
    private final ObjectMapper json = new ObjectMapper();
    private final LlmReviewManagementService providers = mock(LlmReviewManagementService.class);

    private CloudDetectionPlan draft() throws Exception {
        CloudDetectionPlan plan = json.readValue("{\"nodeId\":99,\"steps\":["
            + "{\"kind\":\"SMALL\",\"modelId\":\"0\",\"classes\":[2,0,2]},"
            + "{\"kind\":\"MULTIMODAL\",\"providerId\":\"5\",\"prompt\":\" 环境是否正常 \"},"
            + "{\"kind\":\"VISION\",\"when\":\"ALWAYS\",\"providerId\":\"6\",\"prompt\":\"行人\"},"
            + "{\"kind\":\"SMALL\",\"modelId\":\"0\",\"confidence\":0.82},"
            + "{\"kind\":\"JEV\",\"providerId\":\"9007199254740995\",\"prompt\":\"满足条件\",\"modelName\":\"forged\"}]}",
            CloudDetectionPlan.class);
        plan.name = "混合检测";
        plan.operationId = UUID.randomUUID().toString();
        plan.cameras = Collections.singletonList("grant");
        LlmProvider mm = provider("glm-5.3-flash", false);
        mm.setBaseUrl("https://workup.oortcloudsmart.com:2443/bus/apaas-newapi/v1");
        when(providers.requireAvailable(5L)).thenReturn(mm);
        when(providers.requireAvailable(6L)).thenReturn(provider("vision", true));
        when(providers.requireAvailable(9007199254740995L)).thenReturn(provider("jev-1.14.0", false));
        return plan;
    }

    @Test void geometryBelongsToFirstCameraStepAndCannotBeBypassedByAlways() throws Exception {
        CloudDetectionPlan input = draft();
        JsonNode line = json.readTree("{\"ax\":0.1,\"ay\":0.2,\"bx\":0.8,\"by\":0.9,"
            + "\"positiveIn\":true,\"classId\":0,\"keepAlerts\":true}");
        input.steps.get(0).lineCrossing = line;
        input.steps.get(1).when = "ALWAYS";
        input.validate(false, true);
        ObjectNode rule = input.freeze(gpu(), providers);
        assertFalse(rule.at("/lineCrossing/keepAlerts").asBoolean(true));
        assertEquals("person", rule.at("/labels/0").asText());
        assertEquals("HIT", rule.at("/steps/1/when").asText());
        assertEquals("ALWAYS", rule.at("/steps/2/when").asText());
        assertTrue(rule.at("/steps/0/classes").isEmpty());
        assertEquals(.8, CloudDetectionPlan.publicPlan(rule).at("/steps/0/lineCrossing/bx").asDouble());
        ArrayNode trace = json.createArrayNode();
        ObjectNode start = trace.addObject().put("kind", "SMALL").put("confidence", .92).put("hit", true);
        assertThrows(ServiceException.class, () -> CloudFlowRelay.trace(rule, trace, 1));
        ObjectNode trigger = start.putObject("trigger").put("classId", 0).put("direction", "OUT");
        assertEquals(1, CloudFlowRelay.trace(rule, trace, 1).size());
        trigger.put("direction", "invalid");
        assertThrows(ServiceException.class, () -> CloudFlowRelay.trace(rule, trace, 1));
        ObjectNode wrongType = gpu();
        ((ObjectNode) wrongType.at("/models/0")).put("annotationType", "image_classification");
        assertThrows(ServiceException.class, () -> input.freeze(wrongType, providers));
        input.cameras = Arrays.asList("grant", "second");
        assertThrows(ServiceException.class, () -> input.validate(false, true));
        input.cameras = Collections.emptyList();
        assertThrows(ServiceException.class, () -> input.validateSteps(true));
        input.cameras = Collections.singletonList("grant");
        input.steps.get(0).lineCrossing = null;
        input.steps.get(3).lineCrossing = line;
        assertThrows(ServiceException.class, () -> input.validate(false, true));
    }

    @Test void independentLinesAndLabelsSurviveFreezeAndOnlyActualTriggersAreAccepted() throws Exception {
        CloudDetectionPlan plan = draft();
        CloudDetectionPlan.Step group = new CloudDetectionPlan.Step();
        group.kind = "SMALL";
        CloudDetectionPlan.Step first = plan.steps.get(0);
        CloudDetectionPlan.Step second = json.readValue("{\"kind\":\"SMALL\",\"modelId\":7}", CloudDetectionPlan.Step.class);
        ObjectNode line = json.createObjectNode().put("ax", .1).put("ay", .5).put("bx", .9).put("by", .5)
            .put("positiveIn", true).put("classId", 1);
        second.lineCrossing = line;
        group.models = Arrays.asList(first, second);
        plan.steps.set(0, group);
        plan.validate(false, true);
        ObjectNode gpu = gpu();
        ((ArrayNode)gpu.path("models")).addObject().put("modelId", "7").put("name", "车辆")
            .putObject("labels").put("1", "truck");
        ObjectNode frozen = plan.freeze(gpu, providers);
        assertFalse(frozen.has("lineCrossing"));
        assertTrue(CloudPassageRules.tracked(frozen));
        assertEquals("HIT", frozen.at("/steps/1/when").asText());
        assertEquals(1, CloudDetectionPlan.publicPlan(frozen).at("/steps/0/models/1/lineCrossing/classId").asInt());
        assertEquals("truck", CloudDevicePassages.passageModel(frozen, frozen.path("weights"), "7").at("/labels/1").asText());
        assertThrows(ServiceException.class, () -> CloudDevicePassages.passageModel(frozen, frozen.path("weights"), "0"));
        ArrayNode results = json.createArrayNode();
        results.addObject().put("kind", "SMALL").put("confidence", .91).put("hit", true);
        ObjectNode trigger = results.addObject().put("kind", "SMALL").put("confidence", .94).put("hit", true)
            .putObject("trigger").put("classId", 1).put("direction", "IN");
        JsonNode node = frozen.at("/steps/0");
        assertEquals(1, FlowNode.verify(node, FlowNode.combine(node, results), frozen).path("modelIndex").asInt());
        trigger.put("classId", 0);
        assertThrows(ServiceException.class, () -> FlowNode.verify(node, FlowNode.combine(node, results), frozen));
        first.lineCrossing = line.deepCopy().put("classId", 0).put("ay", .25);
        JsonNode both = CloudDetectionPlan.publicPlan(plan.freeze(gpu, providers));
        assertEquals(.25, both.at("/steps/0/models/0/lineCrossing/ay").asDouble());
        assertEquals(.5, both.at("/steps/0/models/1/lineCrossing/ay").asDouble());
        line.put("classId", 2);
        assertThrows(ServiceException.class, () -> plan.freeze(gpu, providers));
    }

    @Test void allowTwoThousandCharactersPerModelWithoutTruncation() throws Exception {
        CloudDetectionPlan plan = draft();
        String longPrompt = String.join("", Collections.nCopies(2000, "人"));
        for (int i : new int[]{1, 2, 4}) {
            plan.steps.get(i).prompt = longPrompt;
            plan.validate(false, true);
            assertEquals(longPrompt, CloudDetectionPlan.publicPlan(plan.freeze(gpu(), providers)).path("steps").get(i).path("prompt").asText());
            plan.steps.get(i).prompt += "车";
            assertThrows(ServiceException.class, () -> plan.validate(false, true));
            plan.steps.get(i).prompt = longPrompt;
        }
    }

    @Test void aTransientLiveFailureRetriesOnlyOneFreshMemberAfterRevalidation() throws Exception {
        OpenAiVisionClient.LiveVisionFailure unavailable = org.springframework.test.util.ReflectionTestUtils
            .invokeMethod(OpenAiVisionClient.LiveVisionFailure.class, "http", 503);
        CloudFlowModels models = mock(CloudFlowModels.class);
        CloudVisionWorker worker = new CloudVisionWorker(null, null, null, null, null, null, models);
        ArrayNode trace = json.createArrayNode();
        ObjectNode model = json.createObjectNode().put("kind", "VISION");
        byte[] clip = new byte[] {1};
        List<byte[]> frames = Collections.emptyList();
        Runnable recheck = mock(Runnable.class);
        ObjectNode success = json.createObjectNode().put("hit", true);
        when(models.evaluate(model, trace, frames, clip)).thenThrow(unavailable).thenReturn(success).thenThrow(unavailable);
        assertSame(success, worker.evaluateMember(model, trace, frames, clip, System.currentTimeMillis(), recheck));
        assertThrows(OpenAiVisionClient.LiveVisionFailure.class, () -> worker.evaluateMember(model, trace, frames, clip, System.currentTimeMillis(), recheck));
        assertThrows(OpenAiVisionClient.LiveVisionFailure.class, () -> worker.evaluateMember(model, trace, frames, clip, 0L, recheck));
        model.put("kind", "JEV");
        assertThrows(OpenAiVisionClient.LiveVisionFailure.class, () -> worker.evaluateMember(model, trace, frames, clip, System.currentTimeMillis(), recheck));
        verify(recheck, times(2)).run();
        verify(models, times(6)).evaluate(model, trace, frames, clip);
    }

    @Test void eachModelIsValidatedAndOnlyOneDecisionFlowsToTheNextStep() throws Exception {
        CloudDetectionPlan plan = draft();
        CloudDetectionPlan.Step first = plan.steps.get(2);
        CloudDetectionPlan.Step other = json.readValue("{\"kind\":\"VISION\",\"providerId\":7,\"prompt\":\"车辆\"}", CloudDetectionPlan.Step.class);
        when(providers.requireAvailable(7L)).thenReturn(provider("vision-second", true));
        CloudDetectionPlan.Step group = new CloudDetectionPlan.Step();
        group.kind = "VISION";
        group.when = "ALWAYS";
        group.models = Arrays.asList(first, other);
        plan.steps.set(2, group);
        plan.validate(false, true);
        ObjectNode frozen = plan.freeze(gpu(), providers);
        assertFalse(CloudDetectionPlan.publicPlan(frozen).toString().contains("providerIdentity"));
        ObjectNode node = (ObjectNode)frozen.at("/steps/2");
        assertEquals("ANY", node.path("match").asText());
        assertEquals("车辆", node.at("/models/1/prompt").asText());
        when(providers.requireAvailable(first.providerId)).thenThrow(new ServiceException("首个模型已停用"));
        assertEquals("vision-second", CloudFlowModels.cadenceProvider(providers, node).getModelName());
        ArrayNode results = json.createArrayNode();
        results.addObject().put("kind","VISION").put("hit", false).put("confidence", 1);
        results.addObject().put("kind","VISION").put("hit", true).put("confidence", .95);
        ObjectNode any = FlowNode.combine(node, results);
        assertEquals(1, any.path("modelIndex").asInt());
        assertTrue(FlowNode.verify(node, any, null).path("hit").asBoolean());
        node.put("match","ALL");
        assertThrows(ServiceException.class, () -> FlowNode.verify(node, any, null));
        assertFalse(FlowNode.combine(node, results).path("hit").asBoolean());
        ((ObjectNode)results.get(0)).put("hit",true);
        assertTrue(FlowNode.combine(node, results).path("hit").asBoolean());
        other.providerId = first.providerId;
        assertThrows(ServiceException.class, () -> plan.validate(false,true));
        other.kind = "SMALL";
        assertThrows(ServiceException.class, () -> plan.validate(false,true));
    }

    private LlmProvider provider(String name, boolean builtIn) {
        LlmProvider p = new LlmProvider();
        p.setBaseUrl("https://example.invalid/v1");
        p.setModelName(name);
        p.setVisionProvider(builtIn);
        p.setEnabled(true);
        return p;
    }

    private ObjectNode gpu() {
        ObjectNode node = json.createObjectNode().put("nodeId", 25).put("nodeName", "private");
        node.putArray("models").addObject().put("modelId", "0").put("path", "/private/model.pt").put("name", "人车")
            .putObject("labels").put("0", "person").put("2", "car");
        return node;
    }

    @Test void teammateResumingFlowRetainsTrustedWvpOwnerButAnIncomingSourceCannotSetIt() {
        ObjectNode camera = json.createObjectNode().put("grantId", "camera-grant").put("_grantOwner", "creator");
        assertEquals("creator", CloudAiSources.grantOwner(camera, "teammate"));
        ObjectNode fresh = CloudAiSources.safe(camera);
        assertFalse(fresh.has("_grantOwner"));
        assertEquals("teammate", CloudAiSources.grantOwner(fresh, "teammate"));
    }

    @Test void permitsRepeatedModelsAndFreezesOnlyTrustedCatalogFields() throws Exception {
        CloudDetectionPlan plan = draft();
        assertNull(plan.nodeId);
        CloudAiConfiguration config = plan.validate(false, true);
        assertEquals(1, config.models.size());
        assertNull(config.nodeId);
        ObjectNode frozen = plan.freeze(gpu(), providers);
        JsonNode steps = frozen.get("steps");
        assertEquals(5, steps.size());
        assertEquals("[0,2]", steps.get(0).get("classes").toString());
        assertEquals(0.82, steps.get(3).get("confidence").asDouble());
        assertEquals("环境是否正常", steps.get(1).get("prompt").asText());
        assertEquals("FRAMES", steps.get(1).get("inputMode").asText());
        assertEquals("VIDEO", steps.get(2).get("inputMode").asText());
        assertEquals("JEV", steps.get(4).get("inputMode").asText());
        assertEquals("9007199254740995", steps.get(4).get("providerId").asText());
        assertEquals("jev-1.14.0", steps.get(4).get("modelName").asText());
        for (int i = 0; i < steps.size(); i++) {
            assertEquals("ALWAYS", steps.get(i).get("when").asText());
            assertEquals(i == 4, steps.get(i).get("alert").asBoolean());
        }
        String displayed = CloudDetectionPlan.publicPlan(frozen).toString();
        for (String privateField : Arrays.asList("providerIdentity", "weights", "private", "nodeId"))
            assertFalse(displayed.contains(privateField));
        assertTrue(frozen.path("weights").isArray());
        assertEquals(1, frozen.path("weights").size());
    }

    @Test void rejectsTextModelsUnauthorizedChangesAndInvalidCategoriesBeforeDispatch() throws Exception {
        CloudDetectionPlan plan = draft();
        assertNull(CloudDetectionPlan.kind(provider("plain-text", false)));
        assertThrows(ServiceException.class, () -> plan.validate(false, false));
        plan.steps.get(1).when = "IGNORE";
        assertThrows(ServiceException.class, () -> plan.validate(false, true));
        plan.steps.get(1).when = "HIT";
        plan.steps.get(0).classes = Collections.singletonList(999);
        assertThrows(ServiceException.class, () -> plan.freeze(gpu(), providers));
        plan.steps.get(0).classes = Collections.emptyList();
        plan.steps.get(1).providerId = 6L;
        assertThrows(ServiceException.class, () -> plan.freeze(gpu(), providers));
        plan.steps.get(1).providerId = 5L;
        ObjectNode frozen = plan.freeze(gpu(), providers);
        JsonNode step = frozen.at("/steps/4");
        assertNotNull(CloudFlowModels.resolve(providers, step));
        providers.requireAvailable(9007199254740995L).setBaseUrl("https://changed.invalid/v1");
        assertThrows(ServiceException.class, () -> CloudFlowModels.resolve(providers, step));
        plan.steps = Collections.nCopies(33, plan.steps.get(0));
        assertThrows(ServiceException.class, () -> plan.validate(false, true));
    }

    @Test void newLinksContinueOnMissAndExplicitConditionsSurviveSaving() throws Exception {
        CloudDetectionPlan plan = draft();
        ArrayNode miss = json.createArrayNode();
        miss.addObject().put("kind", "SMALL").put("hit", false).put("confidence", 0.04);
        ObjectNode rule = plan.freeze(gpu(), providers);
        assertTrue(CloudFlowModels.accepts(rule.at("/steps/1"), miss));
        assertEquals(1, rule.path("sampleFps").asDouble());
        assertEquals(5, rule.path("preSeconds").asInt());
        assertEquals(10, rule.path("postSeconds").asInt());
        assertEquals(30, rule.at("/steps/1/reportInterval").asInt());
        assertEquals(0.5, rule.at("/steps/0/confidence").asDouble());
        assertEquals(0.8, rule.at("/steps/1/confidence").asDouble());

        CloudDetectionPlan.Step first = plan.steps.get(0);
        assertEquals("ALWAYS", first.incomingRule());
        first.when = "HIT";
        plan.steps.get(1).when = "HIT";
        assertEquals("HIT", first.incomingRule()); // First cloud review after the device result.
        JsonNode displayed = CloudDetectionPlan.publicPlan(plan.freeze(gpu(), providers));
        assertEquals("ALWAYS", displayed.at("/steps/0/when").asText()); // A camera has no preceding model.
        assertEquals("HIT", displayed.at("/steps/1/when").asText());
    }

    @Test void closedEdgeStopsAndAnAlwaysEdgeForwardsEvenAMiss() throws Exception {
        CloudDetectionPlan plan = draft();
        plan.steps.get(1).when = "HIT";
        ObjectNode rule = plan.freeze(gpu(), providers);
        ArrayNode results = json.createArrayNode();
        JsonNode first = rule.at("/steps/0");
        assertTrue(CloudFlowModels.accepts(first, results));
        ObjectNode miss = results.addObject().put("kind", "SMALL").put("hit", false).put("confidence", 0.04);
        assertFalse(CloudFlowModels.accepts(rule.at("/steps/1"), results));
        assertTrue(CloudFlowModels.accepts(rule.at("/steps/2"), results));
        results.addObject().put("kind", "MULTIMODAL").put("hit", false).put("confidence", 0.8);
        assertThrows(ServiceException.class, () -> CloudFlowRelay.trace(rule, results, 2));
        miss.put("hit", true).put("confidence", 0.9).put("modelName", "untrusted").put("private", true);
        ArrayNode safe = CloudFlowRelay.trace(rule, results, 2);
        assertEquals("人车", safe.get(0).get("modelName").asText());
        assertFalse(safe.get(0).has("private"));
        assertFalse(safe.get(0).path("alert").asBoolean());
        miss.put("uncertain", true);
        assertThrows(ServiceException.class, () -> CloudFlowRelay.trace(rule, results, 2));
        miss.remove("uncertain");
        miss.put("confidence", 0.1);
        assertThrows(ServiceException.class, () -> CloudFlowRelay.trace(rule, results, 2));
    }

    @Test void onlyEnabledMatchingStepWithCurrentRevisionCanPublish() throws Exception {
        CloudDetectionPlan plan = draft();
        plan.steps.get(1).alert = true;
        ObjectNode rule = plan.freeze(gpu(), providers).put("revision", 3);
        ObjectNode report = json.createObjectNode().put("stepNumber", 2).put("kind", "MULTIMODAL").put("flowRevision", 3);
        report.putArray("detections");
        ArrayNode trace = report.putArray("trace");
        trace.addObject().put("kind", "SMALL").put("hit", true).put("confidence", 0.99);
        trace.addObject().put("kind", "MULTIMODAL").put("hit", true).put("confidence", 0.97);
        assertEquals("MULTIMODAL", CloudDeviceEvents.verifyFlowReport(rule, report).get("kind").asText());
        assertEquals("混合检测", report.path("flowName").asText());
        report.put("flowRevision", 2);
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.verifyFlowReport(rule, report));
        report.put("flowRevision", 3);
        ((ObjectNode)rule.at("/steps/1")).put("alert", false);
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.verifyFlowReport(rule, report));
    }

    @Test void liveReviewJudgesItsOwnConditionEvenWhenTheSmallModelMisses() throws Exception {
        ObjectNode step = (ObjectNode) draft().freeze(gpu(), providers).at("/steps/2");
        step.put("prompt", "出现人员时告警").put("alert", true);
        ArrayNode previous = json.createArrayNode();
        previous.addObject().put("kind", "SMALL").put("hit", false).put("confidence", 0);
        OpenAiVisionClient client = mock(OpenAiVisionClient.class);
        CloudFlowModels models = new CloudFlowModels(providers, client, null);
        OpenAiVisionClient.VisionDecision decision = new OpenAiVisionClient.VisionDecision();
        decision.setDecision("CONFIRMED");
        decision.setConfidence(BigDecimal.ONE);
        byte[] clip = {1};
        when(client.reviewLiveVideo(any(), anyString(), same(clip))).thenReturn(decision);
        for (String reason : Arrays.asList("未检测到人员", "画面中未出现人员", "未看到任何人。", "无人，未满足告警条件")) {
            decision.setReason(reason);
            ObjectNode value = models.evaluate(step, previous, Collections.emptyList(), clip);
            assertFalse(value.path("hit").asBoolean(), reason);
            assertTrue(value.path("uncertain").asBoolean(), reason);
            assertTrue(value.path("reason").asText().contains(reason));
            ArrayNode trace = previous.deepCopy().add(value);
            assertFalse(CloudFlowModels.accepts(step.deepCopy().put("when", "HIT"), trace));
            assertTrue(CloudFlowModels.accepts(step, trace));
        }
        verify(client, times(4)).reviewLiveVideo(any(), argThat(prompt ->
            prompt.contains("出现人员时告警") && prompt.contains("不满足") && prompt.contains(previous.toString())), same(clip));
        decision.setDecision("REJECTED");
        decision.setReason("未检测到人员");
        ObjectNode rejected = models.evaluate(step, previous, Collections.emptyList(), clip);
        assertFalse(rejected.path("hit").asBoolean());
        assertFalse(rejected.path("uncertain").asBoolean());
        decision.setDecision("CONFIRMED");
        decision.setReason("一名人员从门口走入");
        assertTrue(models.evaluate(step, previous, Collections.emptyList(), clip).path("hit").asBoolean());
    }

    @Test void negativeWordsAloneDoNotInvalidateAnObservation() {
        assertTrue(VisualCondition.contradicts("出现人员时告警", "无人"));
        assertTrue(VisualCondition.contradicts("检测到车辆时告警", "画面中没有车辆"));
        assertTrue(VisualCondition.contradicts("门打开", "门保持关闭，不符合告警条件。"));
        assertFalse(VisualCondition.contradicts("无人时告警", "画面中未出现人员"));
        assertFalse(VisualCondition.contradicts("有人未戴安全帽时告警", "未检测到安全帽"));
        assertFalse(VisualCondition.contradicts("出现人员时告警", "未检测到车辆，发现一名行人"));
        assertFalse(VisualCondition.contradicts("出现人员时告警", "未检测到人员，随后有人进入"));
        assertFalse(VisualCondition.contradicts("出现人员时告警", "未检测到人员佩戴安全帽"));
        assertTrue(VisualCondition.prompt("有人", "单帧画面", null, false).contains("rejected"));
    }

    @Test void jevUsesItsProbabilityWhileOtherModelsRequireAnAffirmativeVerdict() throws Exception {
        ObjectNode rule = draft().freeze(gpu(), providers);
        OpenAiVisionClient.VisionDecision decision = new OpenAiVisionClient.VisionDecision();
        decision.setDecision("REJECTED");
        decision.setConfidence(new BigDecimal("0.92"));
        assertFalse(CloudFlowModels.summary(rule.at("/steps/1"), decision).path("hit").asBoolean());
        assertTrue(CloudFlowModels.summary(rule.at("/steps/4"), decision).path("hit").asBoolean());
        decision.setConfidence(new BigDecimal("0.79"));
        assertFalse(CloudFlowModels.summary(rule.at("/steps/4"), decision).path("hit").asBoolean());
        decision.setDecision("UNCERTAIN");
        assertTrue(CloudFlowModels.summary(rule.at("/steps/1"), decision).path("uncertain").asBoolean());
    }

    @Test void deviceReviewPublishesOneOriginalEventForAnyEnabledHit() throws Exception {
        ObjectNode plan = json.createObjectNode().put("deviceAlert", false);
        ArrayNode rules = plan.putArray("steps");
        rules.addObject().put("alert", false);
        rules.addObject().put("alert", true);
        ArrayNode trace = json.createArrayNode();
        trace.addObject().put("hit", true);
        trace.addObject().put("hit", true);
        ObjectNode last = trace.addObject().put("hit", false);
        assertEquals("REJECTED", DeviceReviewRuntime.verdict(plan, trace, false));
        last.put("uncertain", true);
        assertEquals("MANUAL_REVIEW", DeviceReviewRuntime.verdict(plan, trace, false));
        ((ObjectNode)rules.get(0)).put("alert", true);
        assertEquals("CONFIRMED", DeviceReviewRuntime.verdict(plan, trace, false));
        ((ObjectNode)rules.get(0)).put("alert", false);
        plan.put("deviceAlert", true);
        assertTrue(DeviceReviewRuntime.alarm(plan, trace));
        plan.put("deviceAlert", false);
        last.put("hit", true).remove("uncertain");
        assertEquals("CONFIRMED", DeviceReviewRuntime.verdict(plan, trace, false));
    }
    @Test void segmentationUsesTheArchivedTypeAndFiltersByAreaAndBackgroundByDefault() throws Exception {
        CloudDetectionPlan plan = draft();
        CloudDetectionPlan.Step step = plan.steps.get(0);
        step.modelId = -42L;
        step.annotationType = "object_detection";
        step.classes = Collections.emptyList();
        plan.steps = Collections.singletonList(step);
        assertEquals(-42L, plan.validate(false, false).models.get(0).modelId.longValue());
        ObjectNode catalog = gpu();
        ObjectNode weight = (ObjectNode)catalog.path("models").get(0);
        weight.put("modelId", "-42").put("annotationType", "semantic_segmentation");
        ObjectNode labels = weight.putObject("labels").put("0", "__background__").put("1", "水面");
        JsonNode frozen = plan.freeze(catalog, providers).path("steps").get(0);
        assertEquals(.01, frozen.path("minAreaRatio").asDouble());
        assertEquals("semantic_segmentation", frozen.path("annotationType").asText());
        ObjectNode result = json.createObjectNode().put("classId", 1).put("areaRatio", .01);
        CloudDeviceEvents.verifyArea(frozen, labels, result);
        result.put("areaRatio", .0099);
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.verifyArea(frozen, labels, result));
        result.put("classId", 0).put("areaRatio", .99);
        assertThrows(ServiceException.class, () -> CloudDeviceEvents.verifyArea(frozen, labels, result));
        step.classes = Collections.singletonList(0);
        step.minAreaRatio = .2;
        JsonNode explicit = plan.freeze(catalog, providers).path("steps").get(0);
        assertEquals(.2, explicit.path("minAreaRatio").asDouble());
        CloudDeviceEvents.verifyArea(explicit, labels, result);
        step.minAreaRatio = 10.;
        assertThrows(ServiceException.class, () -> plan.validate(false, false));
        step.minAreaRatio = Double.NaN;
        assertThrows(ServiceException.class, () -> plan.validate(false, false));
    }
}
