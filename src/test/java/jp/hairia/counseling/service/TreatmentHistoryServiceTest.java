package jp.hairia.counseling.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.customer.service.TreatmentHistoryService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TreatmentHistoryServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ProfileService profile = mock(ProfileService.class);
    private final AuditService audit = mock(AuditService.class);
    private final TreatmentHistoryService service = new TreatmentHistoryService(jdbc, profile, audit);
    private final CurrentUser customer = new CurrentUser(10L, "CUSTOMER", 30L);
    private final CurrentUser stylist = new CurrentUser(11L, "HAIRDRESSER", 20L);
    private final CurrentUser salon = new CurrentUser(12L, "SALON", 3L);

    @Test
    void listAuthorizesCustomersAndLinkedStylists() {
        List<Map<String, Object>> rows = List.of(Map.of("id", 1L));
        when(jdbc.queryForList(contains("from customer_treatment_histories"), eq(30L))).thenReturn(rows);

        assertEquals(rows, service.list(customer, 30L));
        assertEquals(rows, service.list(stylist, 30L));
        verify(profile).requireLink(20L, 30L);
        assertThrows(ApiException.class, () -> service.list(customer, 31L));
        assertThrows(ApiException.class, () -> service.list(salon, 30L));
    }

    @Test
    void createChecksOwnerAndValidatesEntryBeforeInserting() {
        assertThrows(ApiException.class, () -> service.create(stylist, 30L, entry("CUT", "2026-01-01", 1, "")));
        assertThrows(ApiException.class, () -> service.create(salon, 30L, entry("CUT", "2026-01-01", 1, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 31L, entry("CUT", "2026-01-01", 1, "")));

        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("INVALID", "2026-01-01", 1, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry(null, "2026-01-01", 1, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", "bad-date", 1, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", null, 1, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", "2999-01-01", 1, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", "2026-01-01", "1", "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", "2026-01-01", 1.5, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", "2026-01-01", 0, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", "2026-01-01", 101, "")));
        assertThrows(ApiException.class, () -> service.create(customer, 30L, entry("CUT", "2026-01-01", 1, "x".repeat(301))));
        when(jdbc.queryForObject(contains("insert into customer_treatment_histories"), eq(Long.class),
                eq(30L), eq("COLOR"), any(), eq(2), eq("note"), eq(10L), eq(true))).thenReturn(51L);
        when(jdbc.queryForObject(contains("insert into customer_treatment_histories"), eq(Long.class),
                eq(30L), eq("COLOR"), any(), eq(2), eq(""), eq(10L), eq(true))).thenReturn(52L);
        assertEquals(52L, service.create(customer, 30L, entry("COLOR", "2026-01-01", 2, null)));
        assertEquals(51L, service.create(customer, 30L, entry("COLOR", "2026-01-01", 2, " note ")));
        verify(audit, times(2)).log(10L, "髪の施術履歴を登録");
    }

    @Test
    void deleteOnlyRemovesCustomerEnteredRowsForOwner() {
        assertThrows(ApiException.class, () -> service.delete(stylist, 1L));
        assertThrows(ApiException.class, () -> service.delete(salon, 1L));
        when(jdbc.update(contains("delete from customer_treatment_histories"), any(Object[].class))).thenReturn(0, 1);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class, () -> service.delete(customer, 2L)).getStatus());

        service.delete(customer, 3L);
        verify(audit).log(10L, "髪の施術履歴を削除");
    }

    @Test
    void recordCounselingEntriesRequiresStylistAndValidList() {
        assertThrows(ApiException.class, () -> service.recordCounselingEntries(customer, 30L, null));
        service.recordCounselingEntries(stylist, 30L, null);
        assertThrows(ApiException.class, () -> service.recordCounselingEntries(stylist, 30L, "not a list"));

        List<Map<String, Object>> tooMany = new ArrayList<>();
        for (int i = 0; i < 21; i++) tooMany.add(entry("CUT", "2026-01-01", 1, ""));
        assertThrows(ApiException.class, () -> service.recordCounselingEntries(stylist, 30L, tooMany));
        assertThrows(ApiException.class, () -> service.recordCounselingEntries(stylist, 30L, List.of("not a map")));
        assertThrows(ApiException.class, () -> service.recordCounselingEntries(stylist, 30L, List.of(entry("BAD", "2026-01-01", 1, ""))));

        when(jdbc.queryForObject(contains("insert into customer_treatment_histories"), eq(Long.class), any(Object[].class)))
                .thenReturn(52L);
        service.recordCounselingEntries(stylist, 30L,
                List.of(entry("BLEACH", "2026-01-01", 1, " note ")));
        verify(profile, atLeastOnce()).requireLink(20L, 30L);
        verify(jdbc).queryForObject(contains("insert into customer_treatment_histories"), eq(Long.class), any(Object[].class));
    }

    @Test
    void analysisQueriesAndHistoryCountHandleNullAndCounts() {
        List<Map<String, Object>> rows = List.of(Map.of("type", "CUT"));
        when(jdbc.queryForList(contains("from customer_treatment_histories"), eq(30L))).thenReturn(rows);
        assertEquals(rows, service.forAnalysis(30L));

        when(jdbc.queryForObject(contains("select count(*)"), eq(Integer.class), eq(30L)))
                .thenReturn(null, 0, 1);
        assertFalse(service.customerHasHistory(30L));
        assertFalse(service.customerHasHistory(30L));
        assertTrue(service.customerHasHistory(30L));
    }

    private static Map<String, Object> entry(String type, String date, Object count, String notes) {
        Map<String, Object> result = new HashMap<>();
        result.put("type", type);
        result.put("date", date);
        result.put("count", count);
        result.put("notes", notes);
        return result;
    }
}
