package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.customer.service.TreatmentHistoryService;
import jp.hairia.roadmap.service.RoadmapService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HairAnalysisServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private AiClient ai;

    @Mock
    private ProfileService profile;

    @Mock
    private TreatmentHistoryService histories;

    @Mock
    private RoadmapService roadmaps;

    @Mock
    private AuditService audit;

    @Mock
    private TransactionTemplate tx;

    private ObjectMapper om;
    private HairAnalysisService service;
    private CurrentUser hairdresser;
    private CurrentUser nonHairdresser;

    @BeforeEach
    void setUp() {
        om = new ObjectMapper();
        service = new HairAnalysisService(jdbc, om, ai, profile, histories, roadmaps, audit, tx);

        hairdresser = mock(CurrentUser.class);
        lenient().when(hairdresser.userId()).thenReturn(200L);
        lenient().when(hairdresser.profileId()).thenReturn(20L);
        lenient().when(hairdresser.isHairdresser()).thenReturn(true);

        nonHairdresser = mock(CurrentUser.class);
        lenient().when(nonHairdresser.isHairdresser()).thenReturn(false);

        lenient().doAnswer(inv -> {
            Consumer<?> action = inv.getArgument(0);
            action.accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
    }

    /**
     * HairAnalysisSupport.parse(input) に合わせた入力マップを生成する。
     * 実際の HairAnalysisSupport のキー名と異なる場合は適宜調整してください。
     */
    private Map<String, Object> sampleRequest(int damage) {
        Map<String, Object> req = new HashMap<>();
        req.put("customerId", 10L);
        req.put("thickness", "MEDIUM");
        req.put("curl", "STRAIGHT");
        req.put("damage", damage);
        req.put("photoText", "観察メモ");
        req.put("histories", List.of());
        return req;
    }

    private void stubConsent(Boolean consented) {
        when(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, 10L))
                .thenReturn(consented);
    }

    private void stubPersistIds(long counselingId, long conditionId) {
        when(jdbc.queryForObject(startsWith("insert into counselings"), eq(Long.class), eq(10L), eq(20L)))
                .thenReturn(counselingId);
        when(jdbc.queryForObject(startsWith("insert into hair_conditions"),
                eq(Long.class), eq(counselingId), any(), any(), anyInt(), any(), any()))
                .thenReturn(conditionId);
    }

    // --- requireAllowed ---

    @Test
    void requireAllowed_nonHairdresserOrNotConsented_throwsForbidden() {
        assertThrows(ApiException.class, () ->
                service.describePhoto(nonHairdresser, Map.of("customerId", 10L, "image", "data:image/png;base64,iVBORw0KGgo=")));

        stubConsent(false);
        ApiException exFalse = assertThrows(ApiException.class, () ->
                service.describePhoto(hairdresser, Map.of("customerId", 10L, "image", "data:image/png;base64,iVBORw0KGgo=")));
        assertEquals(HttpStatus.FORBIDDEN, exFalse.getStatus());

        stubConsent(null);
        ApiException exNull = assertThrows(ApiException.class, () ->
                service.analyze(hairdresser, sampleRequest(2)));
        assertEquals(HttpStatus.FORBIDDEN, exNull.getStatus());
    }

    // --- describePhoto ---

    @Test
    void describePhoto_success_logsAuditAndReturnsText() {
        stubConsent(true);
        String img = "data:image/png;base64,iVBORw0KGgo=";
        when(ai.describePhoto(img)).thenReturn("ツヤがありきれいな髪です。");

        Map<String, Object> res = service.describePhoto(hairdresser, Map.of("customerId", 10L, "image", img));

        assertEquals(Map.of("text", "ツヤがありきれいな髪です。"), res);
        verify(profile).requireLink(20L, 10L);
        verify(audit).log(200L, "写真からAI分析結果を作成");
    }

    // --- analyze ---

    @Test
    void analyze_aiEnabled_success_persistsAndCreatesRoadmap() {
        stubConsent(true);
        when(histories.forAnalysis(10L)).thenReturn(List.of());
        when(ai.enabled()).thenReturn(true);
        when(ai.model()).thenReturn("claude-sonnet-5-5");
        when(ai.analyze(anyString())).thenReturn(Map.of(
                "rank", "B",
                "roadmap", List.of(Map.of("w", "1週目", "t", "保湿ケア", "e", "指通り改善", "n", "毎日継続"))
        ));
        stubPersistIds(101L, 201L);

        Map<String, Object> res = service.analyze(hairdresser, sampleRequest(2));

        assertEquals("ai", res.get("source"));
        assertFalse(res.containsKey("fallbackReason"));
        assertEquals(List.of(), res.get("history"));
        verify(histories).recordCounselingEntries(eq(hairdresser), eq(10L), any());
        verify(roadmaps).createDraft(eq(10L), eq(20L), eq(101L), eq("髪質の改善"), anyList());
        verify(audit).log(200L, "ヘアーカウンセリングの分析を実行");
    }

    @Test
    void analyze_aiEnabled_whenAiThrowsApiException_fallsBackToRuleBased() {
        stubConsent(true);
        when(histories.forAnalysis(10L)).thenReturn(List.of());
        when(ai.enabled()).thenReturn(true);
        when(ai.analyze(anyString())).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "AIタイムアウト"));
        stubPersistIds(102L, 202L);

        Map<String, Object> res = service.analyze(hairdresser, sampleRequest(3));

        assertEquals("AIタイムアウト", res.get("fallbackReason"));
        verify(audit).log(200L, "ヘアーカウンセリングの分析を実行");
    }

    @Test
    void analyze_aiDisabled_fallsBackWithDisabledReason() {
        stubConsent(true);
        when(histories.forAnalysis(10L)).thenReturn(List.of());
        when(ai.enabled()).thenReturn(false);
        stubPersistIds(103L, 203L);

        Map<String, Object> res = service.analyze(hairdresser, sampleRequest(1));

        assertEquals("AI機能が未設定のため、ルールベースの分析を表示しています。", res.get("fallbackReason"));
        verify(ai, never()).analyze(anyString());
    }

    @Test
    void persist_whenJsonSerializationFails_throwsIllegalStateException() throws JsonProcessingException {
        ObjectMapper failingOm = mock(ObjectMapper.class);
        HairAnalysisService failingService = new HairAnalysisService(
                jdbc, failingOm, ai, profile, histories, roadmaps, audit, tx);

        stubConsent(true);
        when(histories.forAnalysis(10L)).thenReturn(List.of());
        when(ai.enabled()).thenReturn(false);
        when(jdbc.queryForObject(startsWith("insert into counselings"), eq(Long.class), eq(10L), eq(20L)))
                .thenReturn(104L);
        when(jdbc.queryForObject(startsWith("insert into hair_conditions"),
                eq(Long.class), eq(104L), any(), any(), anyInt(), any(), any()))
                .thenReturn(204L);
        when(failingOm.writeValueAsString(any())).thenThrow(new JsonProcessingException("serialize error") {});

        assertThrows(IllegalStateException.class, () ->
                failingService.analyze(hairdresser, sampleRequest(2)));
    }
}