package com.ruoyi.vlstream.test.vlstream.data;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.compute.ComputePublicTaskAccess;
import com.ruoyi.vlstream.test.vlstream.enums.AlgorithmAnnotationTypeEnum;
import com.ruoyi.vlstream.test.vlstream.mapper.*;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.*;
import com.ruoyi.vlstream.test.vlstream.service.IVlsAnnotationInstanceService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
@EnabledIfEnvironmentVariable(named = "VLS_DATA_TEST_JDBC", matches = "jdbc:mysql://127\\.0\\.0\\.1:33316/vls_data_test.*")
class SampleIterationIntegrationTest {
    private static AnnotationConfigApplicationContext context;
    private SampleIterationService service;
    private DataManagementService data;
    private JdbcTemplate jdbc;
    private ObjectMapper json;
    private VlsAnnotationInstanceMapper instances;
    private IVlsAnnotationInstanceService writer;
    private Long id;

    @BeforeAll static void open() { context = new AnnotationConfigApplicationContext(DataTestConfiguration.class); }
    @AfterAll static void close() { context.close(); }
    @AfterEach void clear() { TenantContextHolder.clear(); }

    @BeforeEach void prepare() throws Exception {
        DataSource db = context.getBean(DataSource.class);
        DataTestConfiguration.initialize(db);
        TenantContextHolder.setTenantId("tenant-a");
        data = context.getBean(DataManagementService.class);
        jdbc = new JdbcTemplate(db);
        json = context.getBean(ObjectMapper.class);
        SqlSessionTemplate sql = context.getBean(SqlSessionTemplate.class);
        instances = sql.getMapper(VlsAnnotationInstanceMapper.class);
        writer = mock(IVlsAnnotationInstanceService.class);
        service = new SampleIterationService(data, sql.getMapper(DataSampleMapper.class), instances, writer,
            context.getBean(SampleMediaInspector.class), context.getBean(DataMediaStorage.class), json, jdbc,
            context.getBean(PlatformTransactionManager.class));
        DataRequests.Project project = new DataRequests.Project();
        project.setProjectCode("ITER"); project.setAnnotationName("iteration");
        id = data.saveProject(null, project).getId();
    }

    private MockMultipartFile file(int n) throws Exception {
        return new MockMultipartFile("file", "sample" + n + ".png", "image/png", SampleMediaInspectorTest.image(true, n));
    }

    @Test void reviewIsIsolatedAndCannotAdmitTwice() throws Exception {
        assertEquals(1, service.upload(id, "synthetic", file(1)).get("created"));
        assertEquals(1, service.upload(id, "synthetic", file(1)).get("skipped"));
        assertThrows(ServiceException.class, () -> service.upload(id, "hard", file(1)));
        SampleMediaInspector.Inspection info = context.getBean(SampleMediaInspector.class).inspect("other.png", file(1).getBytes());
        assertThrows(ServiceException.class, () -> data.register(id, "other.png", "renamed", file(1).getSize(), "本地", info));
        assertTrue(data.snapshot(id).getSamples().isEmpty());
        Map<?, ?> row = (Map<?, ?>) ((List<?>) service.list(id, "pending", 1, 12).get("records")).get(0);
        String reviewId = row.get("id").toString();
        SampleIterationService.Review review = new SampleIterationService.Review();
        review.setRealistic(true); review.setRelevant(false);
        assertThrows(ServiceException.class, () -> service.review(id, reviewId, review));
        review.setNote("无关"); service.review(id, reviewId, review);
        assertThrows(ServiceException.class, () -> service.upload(id, "false_negative", file(1)));
        PendingSampleImport archived = new PendingSampleImport("images/p.png", "p.png", "renamed", file(1).getSize(), info);
        assertThrows(ServiceException.class, () -> data.registerArchive(id, Collections.singletonList(archived), null));
        assertTrue(data.snapshot(id).getSamples().isEmpty());
        service.upload(id, "synthetic", file(2));
        String second = jdbc.queryForObject("SELECT id FROM vls_synthetic_review WHERE state='pending'", String.class);
        review.setRelevant(true); review.setNote("合格");
        TenantContextHolder.setTenantId("tenant-b");
        assertThrows(ServiceException.class, () -> service.review(id, second, review));
        TenantContextHolder.setTenantId("tenant-a");
        service.review(id, second, review);
        assertThrows(ServiceException.class, () -> service.review(id, second, review));
        AnnotationImage sample = data.snapshot(id).getSamples().get(0);
        assertEquals(second, sample.getSyntheticReviewId());
        assertEquals("accepted", sample.getQualityStatus());
        assertEquals(1L, service.list(id, "approved", 1, 12).get("total"));
    }

    @Test void returnAndAugmentAreDeduplicatedAndRollbackTogether() throws Exception {
        service.upload(id, "hard", file(1));
        assertEquals(1, service.upload(id, "hard", file(1)).get("skipped"));
        AnnotationImage image = data.snapshot(id).getSamples().get(0);
        SampleIterationService.ReturnRequest mark = new SampleIterationService.ReturnRequest();
        mark.setIds(Collections.singletonList(image.getId())); mark.setKind("false_negative");
        service.mark(id, mark);
        assertEquals("false_negative", service.stats(id).get(0).get("kind"));
        assertEquals(0, service.stats(id).get(0).get("annotated"));
        AnnotationInstance label = new AnnotationInstance();
        label.setAnnotationId(id); label.setImageId(image.getId()); label.setLabelId(1L);
        label.setAnnotationType(AlgorithmAnnotationTypeEnum.rect); label.setIsDeleted(0); label.setStatus(1);
        label.setAnnotationData("{\"normalized\":true,\"x\":0.02,\"y\":0.05,\"width\":0.08,\"height\":0.09}");
        instances.insert(label);
        assertEquals(1, service.stats(id).get(0).get("usable"));
        SampleIterationService.AugmentRequest enhance = new SampleIterationService.AugmentRequest();
        enhance.setIds(mark.getIds()); enhance.setOperations(Arrays.asList("rotate90", "crop", "brighten"));
        assertThrows(ServiceException.class, () -> service.augment(id, enhance));
        assertEquals(1, data.snapshot(id).getSamples().size());
        when(writer.batchSaveAnnotations(eq(id), anyLong(), anyList())).thenAnswer(call -> {
            List<AnnotationInstance> values = call.getArgument(2);
            for (AnnotationInstance value : values) {
                value.setImageId(call.getArgument(1)); value.setAnnotationId(id);
                value.setIsDeleted(0); value.setStatus(1); instances.insert(value);
            }
            return true;
        });
        assertEquals(2, service.augment(id, enhance).get("created"));
        assertEquals(0, service.augment(id, enhance).get("created"));
        DatasetSnapshot state = data.snapshot(id);
        assertEquals(3, state.getInstances().size());
        assertEquals(86d, json.readTree(state.getInstances().get(1).getAnnotationData()).path("x").asDouble(), .00001);
        assertEquals(2, state.getSamples().stream().filter(s -> image.getContentSha256().equals(s.getOriginSha256())).count());
    }

    @Test void compareUsesActualJobVersionAndRejectsOtherAlgorithms() throws Exception {
        Path dir = DataTestConfiguration.root().resolve("VLStream-Cloud-Backend-Server/vls-stream/ruoyi-admin/src/main/resources/db/migration/mainline");
        jdbc.execute("DROP TABLE IF EXISTS vls_cloud_training_job");
        String ddl = new String(Files.readAllBytes(dir.resolve("V1_2_0_025__autodl_ssh_compute.sql")), StandardCharsets.UTF_8);
        jdbc.execute(ddl.substring(ddl.indexOf("CREATE TABLE vls_cloud_training_job")));
        jdbc.execute(new String(Files.readAllBytes(dir.resolve("V1_2_0_091__cloud_run_validation_metrics.sql")), StandardCharsets.UTF_8));
        jdbc.execute("DROP TABLE IF EXISTS vls_algorithm_training");
        jdbc.execute("CREATE TABLE vls_algorithm_training(id BIGINT PRIMARY KEY,tenant_id VARCHAR(64),is_deleted INT DEFAULT 0,"
            + "task_name VARCHAR(64),algorithm_id BIGINT,dataset_id BIGINT,train_status VARCHAR(20),end_time DATETIME,"
            + "config_params TEXT,accuracy DOUBLE,precision_value DOUBLE,recall_value DOUBLE,map_value DOUBLE,loss_value DOUBLE)");
        // The task has since been reused on a different dataset. Only its three historical jobs belong here.
        jdbc.update("INSERT INTO vls_algorithm_training(id,tenant_id,task_name,algorithm_id,dataset_id,train_status) "
            + "VALUES (10,'tenant-a','task',77,?,'completed'), (11,'tenant-b','private',77,?,'completed')", id + 1, id);
        SqlSessionTemplate session = context.getBean(SqlSessionTemplate.class);
        session.getConfiguration().addMapper(VlsAlgorithmTrainingMapper.class);
        VlsAlgorithmTrainingMapper mapper = session.getMapper(VlsAlgorithmTrainingMapper.class);
        ComputePublicTaskAccess access = mock(ComputePublicTaskAccess.class);
        IterationAnalysisService analysis = new IterationAnalysisService(data, mapper, access, null, jdbc, json);
        DataRequests.Version version = new DataRequests.Version(); version.setName("frozen");
        Long frozen = data.saveVersion(id, version).getId();
        for (int i = 1; i <= 3; i++) {
            jdbc.update("INSERT INTO vls_cloud_training_job(id,tenant_id,training_id,node_id,container_record_id,dataset_id,version_id,annotation_type,"
                + "snapshot_json,base_model,options_json,run_dir,job_state,validation_metrics) VALUES(?,'tenant-a',10,1,1,?,?,'object_detection','{}','base',?,'dir','COMPLETED',?)",
                "job" + i, id, frozen, "{\"runAlgorithmId\":\"" + (i == 3 ? 88 : 77) + "\"}", "{\"map50\":0." + i + "}");
        }
        assertEquals(3, analysis.runs(id).size());
        Map<String,Object> compared = analysis.compare(id, "job1", "job2");
        assertEquals("unknown", compared.get("validation"));
        assertEquals(.2, json.valueToTree(compared).path("after").path("metrics").path("map50").asDouble());
        assertThrows(ServiceException.class, () -> analysis.compare(id, "job1", "job3"));
        assertThrows(ServiceException.class, () -> analysis.compare(id, "job1", "job1"));
        verify(access, times(2)).training(10L);
    }
}
