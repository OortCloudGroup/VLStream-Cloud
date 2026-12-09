package com.ruoyi.framework.handler;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ruoyi.framework.config.properties.TokenProperties;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("dev")
class CreateAndUpdateMetaObjectHandlerTest {

    /** An audited row as MyBatis-Plus hands it to the fill handler. */
    public static class AuditedRow {
        private String tenantId;
        private String createBy;
        private String createUser;
        private Date createTime;
        private String updateBy;
        private String updateUser;
        private Date updateTime;

        public String getTenantId() { return tenantId; }
        public void setTenantId(String tenantId) { this.tenantId = tenantId; }
        public String getCreateBy() { return createBy; }
        public void setCreateBy(String createBy) { this.createBy = createBy; }
        public String getCreateUser() { return createUser; }
        public void setCreateUser(String createUser) { this.createUser = createUser; }
        public Date getCreateTime() { return createTime; }
        public void setCreateTime(Date createTime) { this.createTime = createTime; }
        public String getUpdateBy() { return updateBy; }
        public void setUpdateBy(String updateBy) { this.updateBy = updateBy; }
        public String getUpdateUser() { return updateUser; }
        public void setUpdateUser(String updateUser) { this.updateUser = updateUser; }
        public Date getUpdateTime() { return updateTime; }
        public void setUpdateTime(Date updateTime) { this.updateTime = updateTime; }
    }

    @Test
    void fillsTenantAndTimesButLeavesAuditUsersEmptyWithoutLogin() {
        Logger logger = (Logger) LoggerFactory.getLogger(CreateAndUpdateMetaObjectHandler.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        Level previousLevel = logger.getLevel();
        events.start();
        logger.addAppender(events);
        logger.setLevel(Level.DEBUG);
        try {
            CreateAndUpdateMetaObjectHandler handler = new CreateAndUpdateMetaObjectHandler(new TokenProperties());
            AuditedRow row = new AuditedRow();
            MetaObject metaObject = SystemMetaObject.forObject(row);

            handler.insertFill(metaObject);
            handler.updateFill(metaObject);

            assertEquals("000000", row.getTenantId());
            assertNotNull(row.getCreateTime());
            assertNotNull(row.getUpdateTime());
            assertNull(row.getCreateBy());
            assertNull(row.getCreateUser());
            assertNull(row.getUpdateBy());
            assertNull(row.getUpdateUser());
            // Scheduled jobs, automatic work orders and anonymous device reports have no login by design.
            assertEquals(0, events.list.stream().filter(event -> event.getLevel() == Level.WARN).count());
            assertFalse(events.list.isEmpty());
            assertTrue(events.list.stream().allMatch(event -> event.getLevel() == Level.DEBUG));
        } finally {
            logger.detachAppender(events);
            events.stop();
            logger.setLevel(previousLevel);
        }
    }
}
