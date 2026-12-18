package jp.hairia.chart.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.notification.service.NotificationService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChartServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private ProfileService profile;

    @Mock
    private AuditService audit;

    @Mock
    private NotificationService notify;

    private ChartService chartService;

    private CurrentUser salonUser;
    private CurrentUser hairdresserUser;
    private CurrentUser customerUser;

    @BeforeEach
    void setUp() {
        chartService = new ChartService(jdbc, profile, audit);
        ReflectionTestUtils.setField(chartService, "notify", notify);

        salonUser = mock(CurrentUser.class);
        lenient().when(salonUser.userId()).thenReturn(100L);
        lenient().when(salonUser.profileId()).thenReturn(10L);
        lenient().when(salonUser.isSalon()).thenReturn(true);
        lenient().when(salonUser.isHairdresser()).thenReturn(false);

        hairdresserUser = mock(CurrentUser.class);
        lenient().when(hairdresserUser.userId()).thenReturn(200L);
        lenient().when(hairdresserUser.profileId()).thenReturn(20L);
        lenient().when(hairdresserUser.isSalon()).thenReturn(false);
        lenient().when(hairdresserUser.isHairdresser()).thenReturn(true);

        customerUser = mock(CurrentUser.class);
        lenient().when(customerUser.userId()).thenReturn(300L);
        lenient().when(customerUser.profileId()).thenReturn(30L);
        lenient().when(customerUser.isSalon()).thenReturn(false);
        lenient().when(customerUser.isHairdresser()).thenReturn(false);
    }

    // --- create ---

    @Test
    void create_nonHairdresser_throwsForbidden() {
        assertThrows(ApiException.class, () ->
                chartService.create(salonUser, Map.of("customerId", 1, "menu", "カット", "plan", "計画")));
        assertThrows(ApiException.class, () ->
                chartService.create(customerUser, Map.of("customerId", 1)));
    }

    @Test
    void create_emptyMenuDefaultsToColor_andCustomMenuUsed() {
        when(jdbc.queryForObject(startsWith("insert into charts"), eq(Long.class), eq(1L), eq(20L), eq("カラー")))
                .thenReturn(501L);
        when(jdbc.queryForObject(startsWith("insert into charts"), eq(Long.class), eq(1L), eq(20L), eq("カット")))
                .thenReturn(502L);

        Map<String, Object> r1 = chartService.create(hairdresserUser, Map.of("customerId", 1, "menu", "", "plan", "p1"));
        assertEquals(Map.of("id", 501L), r1);
        verify(profile).requireLink(20L, 1L);
        verify(audit, times(1)).log(200L, "カルテ作成（下書き）");

        Map<String, Object> r2 = chartService.create(hairdresserUser, Map.of("customerId", 1, "menu", "カット", "plan", "p2"));
        assertEquals(Map.of("id", 502L), r2);
    }

    // --- own (経由テスト) & update ---

    private void stubOwn(long chartId, CurrentUser actor, String status, String plan, String act, String dr) {
        Map<String, Object> row = new HashMap<>();
        row.put("chart_id", chartId);
        row.put("customer_id", 1L);
        row.put("chart_status", status);
        row.put("plan", plan);
        row.put("act", act);
        row.put("dr", dr);
        long profileId = actor.profileId();
        when(jdbc.queryForList(startsWith("select c.chart_id"), eq(chartId), eq(profileId)))
                .thenReturn(List.of(row));
    }

    @Test
    void update_draftStatus_ignoresActAndDrChanges_andUpdatesMemoWhenPresent() {
        stubOwn(1L, hairdresserUser, "DRAFT", "oldPlan", "oldAct", "oldDr");

        Map<String, Object> body = new HashMap<>();
        body.put("plan", "newPlan");
        body.put("act", "ignoredAct");
        body.put("dr", "ignoredDr");
        body.put("memo", "内緒メモ");

        chartService.update(hairdresserUser, 1L, body);

        verify(jdbc).update(startsWith("update treatment_histories"), eq("newPlan"), eq("oldAct"), eq("oldDr"), eq(1L));
        verify(jdbc).update(startsWith("update charts set internal_memo"), eq("内緒メモ"), eq(1L));
    }

    @Test
    void update_inProgressStatus_ignoresPlanChange_andAllowsActDrWithoutMemo() {
        stubOwn(2L, salonUser, "IN_PROGRESS", "fixedPlan", "oldAct", "oldDr");

        Map<String, Object> body = new HashMap<>();
        body.put("plan", "changedPlan");
        body.put("act", "doneAct");
        body.put("dr", "doneDr");

        chartService.update(salonUser, 2L, body);

        verify(jdbc).update(startsWith("update treatment_histories"), eq("fixedPlan"), eq("doneAct"), eq("doneDr"), eq(2L));
        verify(jdbc, never()).update(startsWith("update charts set internal_memo"), any(), anyLong());
    }

    @Test
    void update_confirmedOrShared_whenUnchangedSucceeds_whenChangedThrowsConflict() {
        stubOwn(3L, hairdresserUser, "CONFIRMED", "p", "a", "d");
        chartService.update(hairdresserUser, 3L, Map.of());
        verify(jdbc).update(startsWith("update treatment_histories"), eq("p"), eq("a"), eq("d"), eq(3L));

        // plan 変更で 409
        stubOwn(3L, hairdresserUser, "CONFIRMED", "p", "a", "d");
        ApiException exPlan = assertThrows(ApiException.class, () ->
                chartService.update(hairdresserUser, 3L, Map.of("plan", "diff")));
        assertEquals(HttpStatus.CONFLICT, exPlan.getStatus());

        // act 変更で 409
        stubOwn(3L, hairdresserUser, "CONFIRMED", "p", "a", "d");
        ApiException exAct = assertThrows(ApiException.class, () ->
                chartService.update(hairdresserUser, 3L, Map.of("act", "diff")));
        assertEquals(HttpStatus.CONFLICT, exAct.getStatus());

        // dr 変更で 409
        stubOwn(3L, hairdresserUser, "SHARED", "p", "a", "d");
        ApiException exDr = assertThrows(ApiException.class, () ->
                chartService.update(hairdresserUser, 3L, Map.of("dr", "diff")));
        assertEquals(HttpStatus.CONFLICT, exDr.getStatus());
    }

    @Test
    void own_forbiddenWhenCustomerOrEmptyResult() {
        assertThrows(ApiException.class, () -> chartService.update(customerUser, 1L, Map.of()));

        when(jdbc.queryForList(startsWith("select c.chart_id"), eq(999L), eq(20L)))
                .thenReturn(Collections.emptyList());
        assertThrows(ApiException.class, () -> chartService.update(hairdresserUser, 999L, Map.of()));
    }

    // --- advance ---

    @Test
    void advance_draftToPlanned_andInProgressToConfirmedWithAct() {
        stubOwn(1L, hairdresserUser, "DRAFT", "p", "", "");
        chartService.advance(hairdresserUser, 1L);
        verify(jdbc).update(startsWith("update charts set chart_status"), eq("PLANNED"), eq(1L));
        verify(audit).log(200L, "カルテ→施術予定");

        stubOwn(2L, hairdresserUser, "IN_PROGRESS", "p", "カット完了", "");
        chartService.advance(hairdresserUser, 2L);
        verify(jdbc).update(startsWith("update charts set chart_status"), eq("CONFIRMED"), eq(2L));
        verify(audit).log(200L, "カルテ→確定");
    }

    @Test
    void advance_inProgressBlankAct_throwsBadRequest_andConfirmedThrowsConflict() {
        stubOwn(2L, hairdresserUser, "IN_PROGRESS", "p", "   ", "");
        ApiException exBlank = assertThrows(ApiException.class, () -> chartService.advance(hairdresserUser, 2L));
        assertEquals(HttpStatus.BAD_REQUEST, exBlank.getStatus());

        stubOwn(3L, hairdresserUser, "CONFIRMED", "p", "a", "d");
        ApiException exConf = assertThrows(ApiException.class, () -> chartService.advance(hairdresserUser, 3L));
        assertEquals(HttpStatus.CONFLICT, exConf.getStatus());
    }

    // --- share ---

    @Test
    void share_notConfirmed_throwsConflict() {
        stubOwn(1L, hairdresserUser, "DRAFT", "p", "a", "d");
        ApiException ex = assertThrows(ApiException.class, () -> chartService.share(hairdresserUser, 1L));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void share_confirmedBySalon_notifiesCustomerUser() {
        stubOwn(10L, salonUser, "CONFIRMED", "p", "a", "d");
        when(jdbc.queryForObject("select user_id from customers where customer_id = ?", Long.class, 1L))
                .thenReturn(99L);

        chartService.share(salonUser, 10L);

        verify(profile).requireConsent(1L);
        verify(jdbc).update("update charts set chart_status = 'SHARED' where chart_id = ?", 10L);
        verify(jdbc).update(startsWith("insert into chart_shares"), eq(10L), eq(100L), eq(1L));
        verify(audit).log(100L, "カルテを共有");
        verify(notify).toUser(99L, "CHART_SHARED", "カルテが共有されました", "");
    }

    @Test
    void share_confirmedByHairdresser_notifiesPartner() {
        stubOwn(11L, hairdresserUser, "CONFIRMED", "p", "a", "d");

        chartService.share(hairdresserUser, 11L);

        verify(profile).requireConsent(1L);
        verify(notify).toPartner(hairdresserUser, 1L, "CHART_SHARED", "カルテが共有されました", "");
    }

    // --- list ---

    @Test
    void list_empty_returnsEmptyImmediately() {
        when(jdbc.queryForList(contains("where stylist.salon_id = ?"), eq(10L)))
                .thenReturn(Collections.emptyList());

        List<Map<String, Object>> res = chartService.list(salonUser);
        assertTrue(res.isEmpty());
    }

    @Test
    void list_salonHairdresserAndCustomer_attachesMixtures() {
        Map<String, Object> c1 = new HashMap<>(Map.of("id", 1L, "menu", "カラー"));
        Map<String, Object> c2 = new HashMap<>(Map.of("id", 2L, "menu", "パーマ"));

        when(jdbc.queryForList(contains("where stylist.salon_id = ?"), eq(10L)))
                .thenReturn(List.of(c1, c2));
        when(jdbc.queryForList(contains("where c.hairdresser_id = ?"), eq(20L)))
                .thenReturn(List.of(new HashMap<>(Map.of("id", 1L))));
        when(jdbc.queryForList(contains("where c.customer_id = ? and c.chart_status = 'SHARED'"), eq(30L)))
                .thenReturn(List.of(new HashMap<>(Map.of("id", 2L))));

        Map<String, Object> mix1 = Map.of("chart", 1L, "id", 77L, "name", "アッシュ");
        when(jdbc.queryForList(contains("where t.chart_id in ("), any(Object[].class)))
                .thenReturn(List.of(mix1));

        List<Map<String, Object>> salonRes = chartService.list(salonUser);
        assertEquals(List.of(mix1), salonRes.get(0).get("mix"));
        assertEquals(List.of(), salonRes.get(1).get("mix"));

        chartService.list(hairdresserUser);
        chartService.list(customerUser);
    }

    // --- saveMixtures ---

    @Test
    void saveMixtures_confirmedThrowsConflict_andOver12ThrowsBadRequest() {
        stubOwn(1L, hairdresserUser, "CONFIRMED", "p", "a", "d");
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
                chartService.saveMixtures(hairdresserUser, 1L, List.of())).getStatus());

        stubOwn(1L, hairdresserUser, "DRAFT", "p", "a", "d");
        List<Map<String, Object>> thirteen = IntStream.range(0, 13)
                .mapToObj(i -> Map.<String, Object>of("pid", i))
                .toList();
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                chartService.saveMixtures(hairdresserUser, 1L, thirteen)).getStatus());
    }

    @Test
    void saveMixtures_validItems_handlesUnitsRatioAndAudit() {
        stubOwn(5L, hairdresserUser, "DRAFT", "p", "a", "d");
        when(jdbc.queryForObject("select treatment_history_id from treatment_histories where chart_id = ?", Long.class, 5L))
                .thenReturn(50L);

        Map<String, Object> item1 = new HashMap<>();
        item1.put("pid", 10);
        item1.put("amount", 30);
        item1.put("unit", "ml");
        item1.put("ratio", 1.5);
        item1.put("notes", "1剤");

        Map<String, Object> item2 = new HashMap<>();
        item2.put("pid", 11);
        item2.put("amount", -5);
        item2.put("unit", "invalid");
        item2.put("ratio", -2.0);
        item2.put("notes", "2剤");

        Map<String, Object> item3 = new HashMap<>();
        item3.put("pid", 12);
        item3.put("unit", "%");
        item3.put("ratio", "not-a-number");

        chartService.saveMixtures(hairdresserUser, 5L, List.of(item1, item2, item3));

        verify(jdbc).update("delete from product_mixtures where treatment_history_id = ?", 50L);
        verify(jdbc).update(startsWith("insert into product_mixtures"), eq(50L), eq(10L), eq(30.0), eq("ml"), eq(1.5), eq("1剤"));
        verify(jdbc).update(startsWith("insert into product_mixtures"), eq(50L), eq(11L), eq(0.0), eq("g"), eq(0.0), eq("2剤"));
        verify(jdbc).update(startsWith("insert into product_mixtures"), eq(50L), eq(12L), eq(0.0), eq("%"), isNull(), anyString());
        verify(audit).log(200L, "カラー剤情報を更新");
    }
}