package jp.hairia.counseling.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.notification.service.NotificationService;
import jp.hairia.reservation.service.ReservationService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReservationServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ProfileService profile = mock(ProfileService.class);
    private final AuditService audit = mock(AuditService.class);
    private final NotificationService notify = mock(NotificationService.class);
    private final ReservationService service = new ReservationService(jdbc, profile, audit);
    private final CurrentUser customer = new CurrentUser(10L, "CUSTOMER", 30L);
    private final CurrentUser stylist = new CurrentUser(11L, "HAIRDRESSER", 20L);
    private final CurrentUser salon = new CurrentUser(12L, "SALON", 3L);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "notify", notify);
    }

    @Test
    void listUsesRoleSpecificProfileColumn() {
        List<Map<String, Object>> rows = List.of(Map.of("id", 1L));
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(rows);

        assertEquals(rows, service.list(customer));
        assertEquals(rows, service.list(stylist));
        assertEquals(rows, service.list(salon));
    }

    @Test
    void createRejectsStaffAndInvalidSlotOrMenuAndNote() {
        Map<String, Object> valid = body(LocalDateTime.now().plusDays(1).withHour(10).withMinute(20).withSecond(0).withNano(0));
        assertThrows(ApiException.class, () -> service.create(stylist, valid));
        assertThrows(ApiException.class, () -> service.create(salon, valid));

        assertThrows(ApiException.class, () -> service.create(customer, Map.of("stylistId", 20L, "slot", "invalid", "menu", "カット")));
        assertThrows(ApiException.class, () -> service.create(customer, body(LocalDateTime.now().minusDays(1))));
        assertThrows(ApiException.class, () -> service.create(customer, body(slot(10, 21, 0, 0))));
        assertThrows(ApiException.class, () -> service.create(customer, body(slot(10, 20, 1, 0))));
        assertThrows(ApiException.class, () -> service.create(customer, body(slot(10, 20, 0, 1))));
        assertThrows(ApiException.class, () -> service.create(customer, body(slot(8, 0, 0, 0))));
        assertThrows(ApiException.class, () -> service.create(customer, body(slot(19, 0, 0, 0))));
        assertThrows(ApiException.class, () -> service.create(customer, body(slot(18, 10, 0, 0))));
        assertThrows(ApiException.class, () -> service.create(customer,
                Map.of("stylistId", 20L, "slot", slot(10, 20, 0, 0).toString(), "menu", "unknown")));
        assertThrows(ApiException.class, () -> service.create(customer,
                Map.of("stylistId", 20L, "slot", slot(10, 20, 0, 0).toString(), "menu", "カット", "note", "x".repeat(301))));
    }

    @Test
    void createRejectsUnbookableStylistAndSendsSuccessfulNotification() {
        LocalDateTime at = LocalDate.now().plusDays(1).atTime(18, 0);
        when(jdbc.update(contains("insert into reservations"), eq(30L), eq(at.toString()),
                eq("カット：希望"), eq(20L))).thenReturn(1);

        service.create(customer, Map.of("stylistId", 20L, "slot", at.toString(), "menu", "カット", "note", "希望"));

        verify(profile).requireLink(20L, 30L);
        verify(audit).log(10L, "予約");
        verify(notify).toPartner(customer, 20L, "RESERVATION", "新しい予約が入りました", at.toString().replace("T", " ") + "・カット：希望");

        when(jdbc.update(contains("insert into reservations"), eq(30L), eq(at.toString()),
                eq("カラー"), eq(20L))).thenReturn(0);
        ApiException ex = assertThrows(ApiException.class, () -> service.create(customer,
                Map.of("stylistId", 20L, "slot", at.toString(), "menu", "カラー")));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void cancelSelectsRoleAndRejectsMissingReservation() {
        assertThrows(ApiException.class, () -> service.cancel(customer, 1L));
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1, 1, 1);

        service.cancel(salon, 2L);
        service.cancel(stylist, 3L);
        service.cancel(customer, 4L);

        verify(audit).log(12L, "予約キャンセル");
        verify(audit).log(11L, "予約キャンセル");
        verify(audit).log(10L, "予約キャンセル");
    }

    private static LocalDateTime slot(int hour, int minute, int second, int nano) {
        return LocalDate.now().plusDays(1).atTime(hour, minute, second, nano);
    }

    private static Map<String, Object> body(LocalDateTime dateTime) {
        return Map.of("stylistId", 20L, "slot", dateTime.toString(), "menu", "カット");
    }
}
