package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.notification.service.NotificationService;
import jp.hairia.roadmap.service.RoadmapService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoadmapServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final ProfileService profile = mock(ProfileService.class);
    private final AuditService audit = mock(AuditService.class);
    private final NotificationService notify = mock(NotificationService.class);
    private final RoadmapService service = new RoadmapService(jdbc, mapper, profile, audit);
    private final CurrentUser stylist = new CurrentUser(10L, "HAIRDRESSER", 20L);
    private final CurrentUser customer = new CurrentUser(11L, "CUSTOMER", 30L);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "notify", notify);
    }

    @Test
    void createDraftSerializesEachStep() {
        when(jdbc.queryForObject(contains("insert into treatment_roadmaps"), eq(Long.class),
                eq(30L), eq(32L), eq("goal"), eq(31L))).thenReturn(41L);
        List<Map<String, String>> steps = List.of(Map.of("t", "カラー", "w", "1週", "e", "効果", "n", "注意"));

        service.createDraft(30L, 31L, 32L, "goal", steps);

        verify(jdbc).update(contains("insert into roadmap_details"), eq(41L), eq(1), eq("カラー"), anyString());
    }

    @Test
    void listBuildsStylistAndCustomerViewsAndIgnoresMalformedStepJson() {
        when(jdbc.queryForList(contains("created_by = ?"), eq(20L))).thenReturn(List.of(
                Map.of("roadmap_id", 5L, "customer_id", 30L, "roadmap_status", "DRAFT"),
                Map.of("roadmap_id", 4L, "customer_id", 31L, "roadmap_status", "SHARED")));
        when(jdbc.queryForList(contains("where roadmap_id = ?"), eq(5L))).thenReturn(List.of(
                Map.of("planned_treatment", "カット", "description", "{\"w\":\"1週\",\"e\":\"効果\"}"),
                Map.of("planned_treatment", "カラー", "description", "not-json")));
        when(jdbc.queryForList(contains("where roadmap_id = ?"), eq(4L))).thenReturn(List.of());

        Map<String, Object> output = service.list(stylist);

        @SuppressWarnings("unchecked")
        Map<String, Object> customerPlan = (Map<String, Object>) output.get("30");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> customerSteps = (List<Map<String, Object>>) customerPlan.get("steps");
        assertEquals("効果", customerSteps.get(0).get("e"));
        assertEquals("カラー", customerSteps.get(1).get("t"));
        assertEquals(false, customerPlan.get("shared"));

        when(jdbc.queryForList(contains("roadmap_status = 'SHARED'"), eq(30L))).thenReturn(List.of(
                Map.of("roadmap_id", 9L, "customer_id", 30L, "roadmap_status", "SHARED")));
        when(jdbc.queryForList(contains("where roadmap_id = ?"), eq(9L))).thenReturn(List.of());
        Map<String, Object> customerOutput = service.list(customer);
        assertEquals(true, ((Map<?, ?>) customerOutput.get("30")).get("shared"));

        when(jdbc.queryForList(contains("roadmap_status = 'SHARED'"), eq(32L))).thenReturn(List.of());
        assertTrue(service.list(new CurrentUser(12L, "CUSTOMER", 32L)).isEmpty());
    }

    @Test
    void shareChecksRoleAndLinksAndUpdatesOnlyWhenRoadmapExists() {
        assertThrows(ApiException.class, () -> service.share(customer, 30L));
        when(jdbc.update(contains("update treatment_roadmaps"), any(Object[].class))).thenReturn(0, 1);
        ApiException noRoadmap = assertThrows(ApiException.class, () -> service.share(stylist, 30L));
        assertEquals(HttpStatus.CONFLICT, noRoadmap.getStatus());

        service.share(stylist, 31L);
        verify(profile).requireLink(20L, 31L);
        verify(profile).requireConsent(31L);
        verify(audit).log(10L, "ロードマップを共有");
        verify(notify).toPartner(stylist, 31L, "ROADMAP_SHARED", "ロードマップが共有されました", "");
    }

    @Test
    void updateStepsValidatesRoadmapAndStepCountThenReplacesSteps() {
        assertThrows(ApiException.class, () -> service.updateSteps(customer, 30L, List.of()));
        when(jdbc.queryForList(contains("select max(roadmap_id)"), eq(30L), eq(20L))).thenReturn(List.of());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
                service.updateSteps(stylist, 30L, List.of(Map.of()))).getStatus());
        Map<String, Object> nullId = new HashMap<>();
        nullId.put("id", null);
        when(jdbc.queryForList(contains("select max(roadmap_id)"), eq(32L), eq(20L))).thenReturn(List.of(nullId));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
                service.updateSteps(stylist, 32L, List.of(Map.of()))).getStatus());

        when(jdbc.queryForList(contains("select max(roadmap_id)"), eq(31L), eq(20L)))
                .thenReturn(List.of(new HashMap<>(Map.of("id", 42L))));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                service.updateSteps(stylist, 31L, List.of())).getStatus());
        List<Map<String, Object>> tooMany = new ArrayList<>();
        for (int i = 0; i < 13; i++) tooMany.add(Map.of("t", "step"));
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                service.updateSteps(stylist, 31L, tooMany)).getStatus());

        Map<String, Object> blankTitle = Map.of("t", "", "w", "week", "e", "effect", "n", "note");
        Map<String, Object> longTitle = Map.of("t", "x".repeat(101), "w", "week", "e", "effect", "n", "note");
        service.updateSteps(stylist, 31L, List.of(blankTitle, longTitle));

        verify(jdbc).update(contains("delete from roadmap_details"), any(Object[].class));
        verify(jdbc, times(2)).update(contains("insert into roadmap_details"), any(Object[].class));
        verify(jdbc).update(contains("set roadmap_status = 'DRAFT'"), any(Object[].class));
        verify(audit).log(10L, "ロードマップを修正（再共有が必要）");
    }

    @Test
    void createDraftSurfacesSerializationFailure() throws JsonProcessingException {
        ObjectMapper throwingMapper = mock(ObjectMapper.class);
        when(throwingMapper.writeValueAsString(any()))
                .thenThrow(new JsonProcessingException("serialization error") {});
        RoadmapService failing = new RoadmapService(jdbc, throwingMapper, profile, audit);
        when(jdbc.queryForObject(contains("insert into treatment_roadmaps"), eq(Long.class),
                eq(30L), eq(32L), eq("goal"), eq(31L))).thenReturn(41L);

        assertThrows(IllegalStateException.class, () -> failing.createDraft(30L, 31L, 32L, "goal",
                List.of(Map.of("t", "カラー", "w", "1週", "e", "効果", "n", "注意"))));
    }
}
