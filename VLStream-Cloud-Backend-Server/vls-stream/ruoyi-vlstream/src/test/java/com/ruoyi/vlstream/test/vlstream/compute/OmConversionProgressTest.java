package com.ruoyi.vlstream.test.vlstream.compute;

import com.ruoyi.vlstream.test.vlstream.pojo.entity.AlgorithmTraining;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

@Tag("dev")
@EnabledIfEnvironmentVariable(named="VLS_DATA_TEST_JDBC", matches="jdbc:mysql://127\\.0\\.0\\.1:33316/vls_data_test_smart(?:_[a-zA-Z0-9_]+)?\\?.*")
class OmConversionProgressTest {
    @Test void onlyReportsUnambiguousPhaseForExactTenantExecutionAndWeights() {
        SingleConnectionDataSource ds=new SingleConnectionDataSource(System.getenv("VLS_DATA_TEST_JDBC"),"root","vls-data-test-only",true);
        try {
            JdbcTemplate db=new JdbcTemplate(ds);
            db.execute("CREATE TEMPORARY TABLE vls_om_conversion_job (tenant_id VARCHAR(64),training_id BIGINT,source_job_id CHAR(36),source_pt_path VARCHAR(200),job_state VARCHAR(20),message VARCHAR(500),create_time DATETIME)");
            AlgorithmTraining t=new AlgorithmTraining(); t.setId(42L); t.setTenantId("a"); t.setModelOutputPath("model.pt");
            String insert="INSERT INTO vls_om_conversion_job VALUES(?,42,?,?,'CONVERTING',?,?)";
            for(String[] foreign:new String[][]{{"A","run","model.pt"},{"a","RUN","model.pt"},{"a","run","Model.pt"}})
                db.update(insert,foreign[0],foreign[1],foreign[2],"Hi3519DV500 OM 转换中","2026-12-03 16:00:01");
            assertNull(CloudTrainingService.omPhase(db,t,"run"));
            db.update(insert,"a","run","model.pt","等待转换容器执行；请确认可选服务已启动","2026-12-03 15:00:00");
            assertEquals("WAITING_WORKER",CloudTrainingService.omPhase(db,t,"run"));
            db.update(insert,"a","run","model.pt","Hi3519DV500 OM 转换中","2026-12-03 15:00:01");
            assertEquals("WORKER_STARTED",CloudTrainingService.omPhase(db,t,"run"));
            db.update(insert,"a","run","model.pt","等待转换容器执行","2026-12-03 15:00:01");
            assertNull(CloudTrainingService.omPhase(db,t,"run"));
        } finally { ds.destroy(); }
    }
}
