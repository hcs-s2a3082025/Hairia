package jp.hairia.counseling.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.notification.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class NotificationServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final NotificationService service = new NotificationService(jdbc);

    @Test
    void insertsForUserAndBothPartnerRoles() {
        when(jdbc.queryForList(contains("from customers"), eq(Long.class), eq(8L))).thenReturn(List.of(81L, 82L));
        when(jdbc.queryForList(contains("from hairdressers"), eq(Long.class), eq(9L))).thenReturn(List.of(91L));

        service.toUser(1L, "TYPE", "title", "body");
        service.toPartner(new CurrentUser(2L, "HAIRDRESSER", 3L), 8L, "TYPE", "title", "body");
        service.toPartner(new CurrentUser(4L, "CUSTOMER", 9L), 9L, "TYPE", "title", "body");

        verify(jdbc).update("insert into notifications(user_id, notification_type, title, body) values(?, ?, ?, ?)",
                1L, "TYPE", "title", "body");
        verify(jdbc).update(anyString(), eq(81L), eq("TYPE"), eq("title"), eq("body"));
        verify(jdbc).update(anyString(), eq(82L), eq("TYPE"), eq("title"), eq("body"));
        verify(jdbc).update(anyString(), eq(91L), eq("TYPE"), eq("title"), eq("body"));
    }

    @Test
    void listsAndMarksUnreadNotifications() {
        List<Map<String, Object>> rows = List.of(Map.of("id", 1L, "read", false));
        when(jdbc.queryForList(contains("limit 30"), eq(7L))).thenReturn(rows);

        assertEquals(rows, service.list(7L));
        service.readAll(7L);

        verify(jdbc).update("update notifications set is_read = true where user_id = ? and not is_read", 7L);
    }
}
