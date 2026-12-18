package jp.hairia.counseling.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuditService service = new AuditService(jdbc);

    @Test
    void logAndRecentUseTheRequestedUser() {
        when(jdbc.queryForList(contains("from audit_logs where user_id = ?"), eq(String.class), eq(7L)))
                .thenReturn(List.of("10:30　ログイン"));

        service.log(7L, "ログイン");

        verify(jdbc).update("insert into audit_logs(user_id, action_text) values(?, ?)", 7L, "ログイン");
        assertEquals(List.of("10:30　ログイン"), service.recent(7L));
    }

    @Test
    void recentForSalonRequiresSalonAndUsesItsProfile() {
        CurrentUser salon = new CurrentUser(10L, "SALON", 3L);
        when(jdbc.queryForList(contains("join hairdressers"), eq(String.class), eq(3L)))
                .thenReturn(List.of("2026-01-01 10:30　美容師：予約"));

        assertEquals(List.of("2026-01-01 10:30　美容師：予約"), service.recentForSalon(salon));
        assertThrows(ApiException.class, () -> service.recentForSalon(new CurrentUser(11L, "CUSTOMER", 4L)));
    }
}
