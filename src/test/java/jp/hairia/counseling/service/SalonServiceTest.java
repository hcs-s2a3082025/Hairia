package jp.hairia.counseling.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.salon.service.SalonService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SalonServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final BCryptPasswordEncoder encoder = mock(BCryptPasswordEncoder.class);
    private final AuditService audit = mock(AuditService.class);
    private final SalonService service = new SalonService(jdbc, encoder, audit);
    private final CurrentUser salon = new CurrentUser(10L, "SALON", 3L);
    private final CurrentUser stylist = new CurrentUser(11L, "HAIRDRESSER", 4L);

    @Test
    void salonsIsPublicButStaffListsRequireSalonRole() {
        List<Map<String, Object>> rows = List.of(Map.of("id", 3L, "n", "店舗"));
        when(jdbc.queryForList(contains("from salons"))).thenReturn(rows);
        when(jdbc.queryForList(contains("from hairdressers"), eq(3L))).thenReturn(rows);
        when(jdbc.queryForList(contains("from customers"), eq(3L))).thenReturn(rows);

        assertEquals(rows, service.salons());
        assertEquals(rows, service.stylists(salon));
        assertEquals(rows, service.customers(salon));
        assertThrows(ApiException.class, () -> service.stylists(stylist));
        assertThrows(ApiException.class, () -> service.customers(stylist));
    }

    @Test
    void addStylistValidatesRoleAndRequiredFields() {
        assertThrows(ApiException.class, () -> service.addStylist(stylist,
                Map.of("name", "A", "email", "a@example.com", "password", "password")));
        assertThrows(ApiException.class, () -> service.addStylist(salon,
                Map.of("name", "", "email", "a@example.com", "password", "password")));
        assertThrows(ApiException.class, () -> service.addStylist(salon,
                Map.of("name", "A", "email", "invalid", "password", "password")));
        assertThrows(ApiException.class, () -> service.addStylist(salon,
                Map.of("name", "A", "email", "a@example.com", "password", "short")));
    }

    @Test
    void addStylistRejectsDuplicateEmail() {
        when(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, "a@example.com"))
                .thenReturn(1);
        assertThrows(ApiException.class, () -> service.addStylist(salon,
                Map.of("name", "A", "email", "A@EXAMPLE.COM", "password", "password")));
    }

    @Test
    void addStylistCreatesAccountAndAudits() {
        when(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, "a@example.com"))
                .thenReturn(0);
        when(encoder.encode("password")).thenReturn("hash");
        when(jdbc.queryForObject(contains("insert into users"), eq(Long.class), eq("a@example.com"), eq("hash")))
                .thenReturn(20L);
        Map<String, Object> body = Map.of("name", "A", "email", "A@EXAMPLE.COM", "password", "password");

        service.addStylist(salon, body);

        verify(jdbc).update("insert into hairdressers(user_id, salon_id, display_name) values(?, ?, ?)", 20L, 3L, "A");
        verify(audit).log(10L, "美容師アカウントを追加: A");
    }

    @Test
    void addStylistAllowsNullDuplicateCount() {
        when(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, "b@example.com"))
                .thenReturn(null);
        when(encoder.encode("password")).thenReturn("hash");
        when(jdbc.queryForObject(contains("insert into users"), eq(Long.class), eq("b@example.com"), eq("hash")))
                .thenReturn(21L);

        service.addStylist(salon, Map.of("name", "B", "email", "B@EXAMPLE.COM", "password", "password"));

        verify(jdbc).update(contains("insert into hairdressers"), eq(21L), eq(3L), eq("B"));
    }

    @Test
    void removeStylistChecksMembershipAndAuditsRemoval() {
        assertThrows(ApiException.class, () -> service.removeStylist(stylist, 20L));
        when(jdbc.update(contains("update hairdressers set salon_id = null"), any(Object[].class))).thenReturn(0, 1);
        assertThrows(ApiException.class, () -> service.removeStylist(salon, 20L));

        service.removeStylist(salon, 21L);
        verify(audit).log(10L, "美容師を所属から外した");
    }
}
