package com.ruoyi.vlstream.test.vlstream.service;

import com.ruoyi.common.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("dev")
class VlsAssistantHistoryTest {
    private final String id = UUID.randomUUID().toString();
    private final VlsEventReportApplicationService events = mock(VlsEventReportApplicationService.class);
    private final VideoSquareHostingService video = mock(VideoSquareHostingService.class);
    private VlsAssistantHistory history;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setup() {
        DriverManagerDataSource db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
            + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        ResourceDatabasePopulator schema = new ResourceDatabasePopulator(new FileSystemResource(
            "../ruoyi-admin/src/main/resources/db/migration/mainline/V1_2_0_095__assistant_conversation_history.sql"));
        schema.setSqlScriptEncoding("UTF-8");
        schema.execute(db);
        jdbc = new JdbcTemplate(db);
        history = new VlsAssistantHistory(jdbc, video, events) {
            @Override Scope scope(String who) {
                return new Scope("tenant".equals(who) ? "other" : "t", hash("other".equals(who) ? "other" : "owner"),
                    hash("permissions".equals(who) ? "revoked" : "current"));
            }
        };
    }

    private VlsAssistantHistory.Message message(String text) {
        VlsAssistantHistory.Message message = new VlsAssistantHistory.Message();
        message.setRequestId(UUID.randomUUID().toString());
        message.setQuestion(text);
        message.setAnswer("答复 " + text);
        return message;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> messages(long before) {
        return (List<Map<String, Object>>) history.read("me", id, before).get("messages");
    }

    @Test
    void deletingOnlyMyThreadRemovesTextAndRejectsLateWritesWithoutRemovingEvents() {
        String other = UUID.randomUUID().toString();
        history.append("me", id, message("问题"));
        history.recordAlert(id, UUID.randomUUID().toString(), "有人离开", "2136419259369230337");
        history.append("me", other, message("保留"));
        assertEquals("2136419259369230337", messages(0).get(1).get("eventId"));
        history.delete("me", id);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM vls_assistant_message WHERE conversation_id=?", Integer.class, id));
        assertEquals("", jdbc.queryForObject("SELECT title FROM vls_assistant_conversation WHERE deleted=1 AND id=?", String.class, id));
        assertThrows(ServiceException.class, () -> messages(0));
        assertThrows(ServiceException.class, () -> history.append("me", id, message("迟到的消息")));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM vls_assistant_message", Integer.class));
        assertNotNull(history.read("me", other, 0));
        verifyNoInteractions(events);
    }

    @Test
    void newLoginCanReopenButWrongOwnerTenantAndChangedPermissionsCannotReadAppendOrDelete() {
        history.append("me", id, message("问题"));
        assertNotNull(history.read("same-account-new-session", id, 0));
        for (String who : new String[]{"other", "tenant", "permissions"}) {
            assertThrows(ServiceException.class, () -> history.read(who, id, 0));
            assertThrows(ServiceException.class, () -> history.delete(who, id));
            assertThrows(ServiceException.class, () -> history.append(who, id, message("错误的写入")));
            assertThrows(ServiceException.class, () -> history.delivery(who, id, 123L));
        }
        assertThrows(ServiceException.class, () -> history.delivery("me", id, 123L));
        assertEquals(1, messages(0).size());
        verifyNoInteractions(events);
    }

    @Test
    void saveIsIdempotentAndOlderPagesAreInChronologicalOrder() {
        VlsAssistantHistory.Message first = message("0");
        history.append("me", id, first);
        history.append("me", id, first);
        for (int i = 1; i <= 51; i++) history.append("me", id, message(Integer.toString(i)));
        List<Map<String, Object>> recent = messages(0);
        assertEquals(50, recent.size());
        assertEquals("2", recent.get(0).get("question"));
        assertEquals("答复 51", recent.get(49).get("answer"));
        List<Map<String, Object>> older = messages(Long.parseLong(recent.get(0).get("cursorId").toString()));
        assertEquals(2, older.size());
        assertEquals("答复 0", older.get(0).get("answer"));
    }

    @Test
    void doNotStoreCredentialsOrMediaInTitlesAndTranscripts() {
        history.append("me", id, message("https://example.invalid/?sign=never-store"));
        history.append("me", id, message("密码：never-store"));
        history.append("me", id, message("data:image/png;base64,never-store"));
        assertFalse(messages(0).toString().contains("never-store"));
        assertFalse(jdbc.queryForObject("SELECT title FROM vls_assistant_conversation", String.class).contains("never-store"));
    }
}
