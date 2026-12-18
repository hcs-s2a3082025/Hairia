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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CounselingServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private ProfileService profile;

    @Mock
    private TreatmentHistoryService histories;

    @Mock
    private RoadmapService roadmaps;

    @Mock
    private AuditService audit;

    private ObjectMapper om;
    private CounselingService service;
    private CurrentUser hairdresser;
    private CurrentUser nonHairdresser;

    @BeforeEach
    void setUp() {
        om = new ObjectMapper();
        service = new CounselingService(jdbc, om, profile, histories, roadmaps, audit);

        hairdresser = mock(CurrentUser.class);
        lenient().when(hairdresser.userId()).thenReturn(200L);
        lenient().when(hairdresser.profileId()).thenReturn(20L);
        lenient().when(hairdresser.isHairdresser()).thenReturn(true);

        nonHairdresser = mock(CurrentUser.class);
        lenient().when(nonHairdresser.isHairdresser()).thenReturn(false);
    }

    @Test
    void staticHelpers_isSupportedColorAndColorLevel() {
        assertTrue(CounselingService.isSupportedColor("ナチュラルブラウン"));
        assertTrue(CounselingService.isSupportedColor("#aabbcc"));
        assertFalse(CounselingService.isSupportedColor(null));
        assertFalse(CounselingService.isSupportedColor("不明な色"));

        assertEquals(0.0, CounselingService.colorLevel("ナチュラルブラウン"));
        assertTrue(CounselingService.colorLevel("#80594e") >= 0.0);
        assertTrue(CounselingService.colorLevel("#ffffff") >= 0.0);
    }

    @Test
    void analyze_permissionAndValidationErrors() {
        assertThrows(ApiException.class, () ->
                service.analyze(nonHairdresser, Map.of("customerId", 10L)));

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                service.analyze(hairdresser, Map.of("customerId", 10L, "type", "invalid"))).getStatus());

        // color で完了済みの HAIR 分析がない場合（null と 0 の両方）
        when(jdbc.queryForObject(startsWith("select count(*) from counselings"), eq(Integer.class), eq(10L)))
                .thenReturn(null, 0);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
                service.analyze(hairdresser, Map.of("customerId", 10L, "type", "color", "col", "アッシュブラウン"))).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
                service.analyze(hairdresser, Map.of("customerId", 10L, "type", "color", "col", "アッシュブラウン"))).getStatus());

        // color で未対応カラー
        when(jdbc.queryForObject(startsWith("select count(*) from counselings"), eq(Integer.class), eq(10L)))
                .thenReturn(1);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                service.analyze(hairdresser, Map.of("customerId", 10L, "type", "color", "col", "未知の色"))).getStatus());
    }

    @Test
    void analyze_hair_withoutAndWithPhotoAndHistories() {
        List<Map<String, Object>> historyRows = List.of(
                Map.of("type", "BLEACH", "date", "2026-01-01", "count", 1, "notes", "全体"),
                Map.of("type", "PERM", "date", "2026-02-01", "count", 2, "notes", ""),
                historyWithNullNotes()
        );
        when(histories.forAnalysis(10L)).thenReturn(historyRows);
        when(jdbc.queryForObject(startsWith("insert into counselings"), eq(Long.class), eq(10L), eq(20L), eq("HAIR")))
                .thenReturn(100L, 101L);
        when(jdbc.queryForObject(startsWith("insert into hair_conditions"),
                eq(Long.class), anyLong(), any(), any(), anyInt(), anyString(), any(), any()))
                .thenReturn(200L, 201L);

        Map<String, Object> reqNoPhoto = new HashMap<>();
        reqNoPhoto.put("customerId", 10L);
        reqNoPhoto.put("type", "hair");
        reqNoPhoto.put("th", "普通");
        reqNoPhoto.put("cu", "ややうねり");
        reqNoPhoto.put("dm", 2);
        reqNoPhoto.put("note", "メモ");
        reqNoPhoto.put("histories", List.of());
        reqNoPhoto.put("photo", 42);

        Map<String, Object> res1 = service.analyze(hairdresser, reqNoPhoto);
        assertEquals("hair", res1.get("type"));
        assertEquals(false, res1.get("photoProvided"));
        verify(profile, never()).requireAiConsent(anyLong());

        Map<String, Object> reqWithPhoto = new HashMap<>(reqNoPhoto);
        reqWithPhoto.put("photo", "data:image/png;base64,iVBORw0KGgo=");
        reqWithPhoto.put("dm", 99); // 5 にクランプされる想定

        Map<String, Object> res2 = service.analyze(hairdresser, reqWithPhoto);
        assertEquals(true, res2.get("photoProvided"));
        assertEquals(5, res2.get("dm"));
        verify(profile).requireAiConsent(10L);
        verify(audit, times(2)).log(200L, "髪の状態分析を実行");
    }

    private static Map<String, Object> historyWithNullNotes() {
        Map<String, Object> history = new HashMap<>();
        history.put("type", "CUT");
        history.put("date", "2026-03-01");
        history.put("count", 1);
        history.put("notes", null);
        return history;
    }

    @Test
    void analyze_color_levelA_levelB_and_levelCWithHexAndCautions() {
        when(jdbc.queryForObject(startsWith("select count(*) from counselings"), eq(Integer.class), eq(10L)))
                .thenReturn(1);
        when(jdbc.queryForObject(startsWith("insert into counselings"), eq(Long.class), eq(10L), eq(20L), eq("COLOR")))
                .thenReturn(301L, 302L, 303L, 304L);
        when(jdbc.queryForObject(startsWith("insert into hair_conditions"),
                eq(Long.class), anyLong(), any(), any(), anyInt(), anyString(), any(), isNull()))
                .thenReturn(401L, 402L, 403L, 404L);
        when(jdbc.queryForObject(startsWith("insert into desired_colors"),
                eq(Long.class), anyLong(), anyString(), anyBoolean(), any()))
                .thenReturn(501L, 502L, 503L, 504L);

        // レベル A（score < 2.2）: ナチュラルブラウン (0.0) + dmg=1 -> 0.0
        when(histories.forAnalysis(10L)).thenReturn(List.of());
        Map<String, Object> resA = service.analyze(hairdresser, Map.of(
                "customerId", 10L, "type", "color", "col", "ナチュラルブラウン", "dm", 1, "st", "ボブ"));
        assertEquals("A", resA.get("lv"));

        // レベル B（2.2 <= score < 3.6）: アッシュブラウン (1.0) + dmg=3 -> 2.2
        Map<String, Object> resB = service.analyze(hairdresser, Map.of(
                "customerId", 10L, "type", "color", "col", "アッシュブラウン", "dm", 3, "st", "ミディアム"));
        assertEquals("B", resB.get("lv"));

        when(histories.forAnalysis(10L)).thenReturn(List.of(
                Map.of("type", "PERM", "date", "2026-03-01", "count", 1, "notes", "パーマ")
        ));
        Map<String, Object> resWithPerm = service.analyze(hairdresser, Map.of(
                "customerId", 10L, "type", "color", "col", "アッシュブラウン", "dm", 4));
        assertEquals("B", resWithPerm.get("lv"));

        // レベル C（score >= 3.6）+ 16進カラー小文字 + BLEACH ありで cautions 分岐を通す
        when(histories.forAnalysis(10L)).thenReturn(List.of(
                Map.of("type", "BLEACH", "date", "2026-03-01", "count", 1, "notes", "ブリーチ")
        ));
        Map<String, Object> resC = service.analyze(hairdresser, Map.of(
                "customerId", 10L, "type", "color", "col", "#c9ad98", "dm", 4, "st", "ロング"));
        assertEquals("C", resC.get("lv"));
        verify(roadmaps, times(4)).createDraft(eq(10L), eq(20L), anyLong(), anyString(), anyList());
        verify(audit, times(4)).log(200L, "AI分析を実行");
    }

    @Test
    void analyze_whenJsonSerializationFails_throwsIllegalStateException() throws JsonProcessingException {
        ObjectMapper failingOm = mock(ObjectMapper.class);
        CounselingService failingService = new CounselingService(
                jdbc, failingOm, profile, histories, roadmaps, audit);

        when(histories.forAnalysis(10L)).thenReturn(List.of());
        when(jdbc.queryForObject(startsWith("insert into counselings"), eq(Long.class), eq(10L), eq(20L), eq("HAIR")))
                .thenReturn(600L);
        when(jdbc.queryForObject(startsWith("insert into hair_conditions"),
                eq(Long.class), anyLong(), any(), any(), anyInt(), anyString(), any(), any()))
                .thenReturn(700L);
        when(failingOm.writeValueAsString(any())).thenThrow(new JsonProcessingException("json error") {});

        assertThrows(IllegalStateException.class, () ->
                failingService.analyze(hairdresser, Map.of("customerId", 10L, "type", "hair", "dm", 2)));
    }
}