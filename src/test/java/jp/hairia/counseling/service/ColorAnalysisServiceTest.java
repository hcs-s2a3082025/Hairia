package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.roadmap.service.RoadmapService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ColorAnalysisServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private AiClient ai;

    @Mock
    private ProfileService profile;

    @Mock
    private RoadmapService roadmaps;

    @Mock
    private AuditService audit;

    @Mock
    private TransactionTemplate tx;

    private ObjectMapper om;
    private ColorAnalysisService service;
    private CurrentUser hairdresser;
    private CurrentUser nonHairdresser;

    @BeforeEach
    void setUp() {
        om = new ObjectMapper();
        service = new ColorAnalysisService(jdbc, om, ai, profile, roadmaps, audit, tx);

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
     * ColorAnalysisSupport.parse(b) に合わせた入力マップを生成する。
     * 実際の ColorInput のキー名と異なる場合は該当キーを調整してください。
     */
    private Map<String, Object> sampleRequest(String goal, String style, int damage) {
        Map<String, Object> hair = new HashMap<>();
        hair.put("thickness", "MEDIUM");
        hair.put("curl", "STRAIGHT");
        hair.put("damage", damage);
        hair.put("bleachCount", 0);
        hair.put("permed", false);
        hair.put("straightened", false);

        Map<String, Object> req = new HashMap<>();
        req.put("customerId", 10L);
        req.put("name", "ミルクティーベージュ");
        req.put("hex", "#C8A988");
        req.put("current", "黒髪・暗め");
        req.put("goal", goal);
        req.put("style", style);
        req.put("hair", hair);
        return req;
    }

    private void stubPersistIds(long counselingId, long desiredColorId) {
        when(jdbc.queryForObject(startsWith("insert into counselings"), eq(Long.class), eq(10L), eq(20L)))
                .thenReturn(counselingId);
        when(jdbc.queryForObject(startsWith("insert into desired_colors"),
                eq(Long.class), eq(counselingId), any(), any(), anyBoolean(), any()))
                .thenReturn(desiredColorId);
    }

    @Test
    void analyze_nonHairdresser_throwsForbidden() {
        assertThrows(ApiException.class, () -> service.analyze(nonHairdresser, Map.of("customerId", 10L)));
    }

    @Test
    void analyze_aiEnabledAndConsented_success_withBlankGoalAndStyle() {
        when(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, 10L))
                .thenReturn(true);
        when(ai.enabled()).thenReturn(true);
        when(ai.model()).thenReturn("claude-sonnet-5-5");
        when(ai.analyzeColor(anyString())).thenReturn(Map.of(
                "feasibility", "B",
                "sessions", 2,
                "bleachTimes", 1,
                "cautions", List.of("ブリーチ後の保湿"),
                "roadmap", List.of(Map.of("w", "1週目", "t", "ケア", "e", "手触り改善", "n", "無理なカラー回避"))
        ));
        stubPersistIds(101L, 201L);

        Map<String, Object> res = service.analyze(hairdresser, sampleRequest("", "", 2));

        assertNotNull(res);
        assertFalse(res.containsKey("fallbackReason"));
        verify(profile).requireLink(20L, 10L);
        verify(roadmaps).createDraft(eq(10L), eq(20L), eq(101L), anyString(), anyList());
        verify(audit).log(200L, "カラー分析を実行");
    }

    @Test
    void analyze_aiEnabledWithNoBleachDoesNotRequireBleaching() {
        when(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, 10L))
                .thenReturn(true);
        when(ai.enabled()).thenReturn(true);
        when(ai.model()).thenReturn("claude-test");
        when(ai.analyzeColor(anyString())).thenReturn(Map.of(
                "feasibility", "A",
                "sessions", 1,
                "bleachTimes", 0,
                "cautions", List.of(),
                "roadmap", List.of()));
        stubPersistIds(106L, 206L);

        assertEquals("A", service.analyze(hairdresser, sampleRequest("goal", "style", 1)).get("feasibility"));
    }

    @Test
    void analyze_aiEnabledAndConsented_whenAiThrowsApiException_fallsBackToRuleBased() {
        when(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, 10L))
                .thenReturn(true);
        when(ai.enabled()).thenReturn(true);
        when(ai.analyzeColor(anyString())).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY, "AI応答エラー"));
        stubPersistIds(102L, 202L);

        Map<String, Object> res = service.analyze(hairdresser, sampleRequest("透明感", "ボブ", 3));

        assertEquals("AI応答エラー", res.get("fallbackReason"));
        verify(audit).log(200L, "カラー分析を実行");
    }

    @Test
    void analyze_notConsented_usesRuleBasedWithConsentMessage() {
        when(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, 10L))
                .thenReturn(false);
        when(ai.enabled()).thenReturn(true);
        stubPersistIds(103L, 203L);

        Map<String, Object> res = service.analyze(hairdresser, sampleRequest("ツヤ感", "", 1));

        assertEquals("お客様がAI利用に同意していないため、ルールベースの分析を表示しています。", res.get("fallbackReason"));
        verify(ai, never()).analyzeColor(anyString());
    }

    @Test
    void analyze_consentedButAiDisabled_usesRuleBasedWithDisabledMessage() {
        when(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, 10L))
                .thenReturn(true);
        when(ai.enabled()).thenReturn(false);
        stubPersistIds(104L, 204L);

        Map<String, Object> res = service.analyze(hairdresser, sampleRequest("", "ロング", 2));

        assertEquals("AI機能が未設定のため、ルールベースの分析を表示しています。", res.get("fallbackReason"));
        verify(ai, never()).analyzeColor(anyString());
    }

    @Test
    void persist_whenJsonSerializationFails_throwsIllegalStateException() throws JsonProcessingException {
        ObjectMapper failingOm = mock(ObjectMapper.class);
        ColorAnalysisService failingService = new ColorAnalysisService(
                jdbc, failingOm, ai, profile, roadmaps, audit, tx);

        when(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, 10L))
                .thenReturn(false);
        when(jdbc.queryForObject(startsWith("insert into counselings"), eq(Long.class), eq(10L), eq(20L)))
                .thenReturn(105L);
        when(jdbc.queryForObject(startsWith("insert into desired_colors"),
                eq(Long.class), eq(105L), any(), any(), anyBoolean(), any()))
                .thenReturn(205L);
        when(failingOm.writeValueAsString(any())).thenThrow(new JsonProcessingException("boom") {});

        assertThrows(IllegalStateException.class, () ->
                failingService.analyze(hairdresser, sampleRequest("目標", "スタイル", 1)));
    }
}