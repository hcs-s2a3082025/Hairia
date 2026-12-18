package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RuleBasedHairAnalyzerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    @Test
    void analyze_rankA_lowDamage_noHistoryAndDefaultCautions() {
        HairInput in = new HairInput("観察", "普通", "直毛", 1, List.of());
        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("rule", res.get("source"));
        assertEquals("rule-v1", res.get("model"));
        assertEquals("A", res.get("rank"));
        assertEquals("健康", res.get("rankLabel"));
        assertEquals(90, res.get("score"));

        @SuppressWarnings("unchecked")
        Map<String, Object> bleach = (Map<String, Object>) res.get("bleach");
        assertEquals(3, bleach.get("maxTimes"));
        assertEquals(4, bleach.get("intervalWeeks"));

        @SuppressWarnings("unchecked")
        List<String> cautions = (List<String>) res.get("cautions");
        assertEquals(1, cautions.size());
        assertTrue(cautions.get(0).contains("大きな注意点は見当たりません"));
    }

    @Test
    void analyze_rankA_thinHairReducesAvailableBleach() {
        HairInput in = new HairInput("観察", "細い", "直毛", 1, List.of());

        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("A", res.get("rank"));
        @SuppressWarnings("unchecked")
        Map<String, Object> bleach = (Map<String, Object>) res.get("bleach");
        assertEquals(2, bleach.get("maxTimes"));
    }

    @Test
    void analyze_rankB_thinHairAdjustsMaxBleachAndScore() {
        // damage=2 -> 76, thickness="細い" -> -5 => 71 (idx=1, rank=B), maxBleach = 2-1=1
        HairInput in = new HairInput("観察", "細い", "軽いくせ", 2, List.of());
        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("B", res.get("rank"));
        assertEquals("良好", res.get("rankLabel"));
        assertEquals(71, res.get("score"));

        @SuppressWarnings("unchecked")
        Map<String, Object> bleach = (Map<String, Object>) res.get("bleach");
        assertEquals(1, bleach.get("maxTimes"));
        assertEquals(4, bleach.get("intervalWeeks"));
    }

    @Test
    void analyze_thinRankCDoesNotReduceSingleBleachAllowance() {
        HairInput in = new HairInput("観察", "細い", "直毛", 3, List.of());

        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("C", res.get("rank"));
        @SuppressWarnings("unchecked")
        Map<String, Object> bleach = (Map<String, Object>) res.get("bleach");
        assertEquals(1, bleach.get("maxTimes"));
    }

    @Test
    void analyze_rankC_thickHairAndAllHistoryRecencyAndTypes() {
        // damage=3 -> 58, thickness="太い" -> +3 => 61
        // 履歴で recency の null(0.8), <=3ヶ月(1.0), <=12ヶ月(0.7), >12ヶ月(0.4) と全種別を通す
        List<HairInput.Treatment> history = List.of(
                new HairInput.Treatment("カラー", TODAY.minusMonths(2), 1),        // w=1.0 -> -2
                new HairInput.Treatment("トリートメント", TODAY.minusMonths(1), 5), // count clamped to 3, w=1.0 -> +3
                new HairInput.Treatment("その他", TODAY.minusMonths(6), 1),         // w=0.7, default -> 0
                new HairInput.Treatment("パーマ", TODAY.minusMonths(18), 1),       // w=0.4 -> -1.6 (recentPerm false)
                new HairInput.Treatment("縮毛矯正", null, 1)                        // w=0.8 -> -4.8 (recentPerm true)
        );
        HairInput in = new HairInput("観察", "太い", "強いくせ", 3, history);
        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("C", res.get("rank"));
        assertEquals("注意が必要", res.get("rankLabel"));

        @SuppressWarnings("unchecked")
        List<String> cautions = (List<String>) res.get("cautions");
        assertTrue(cautions.stream().anyMatch(s -> s.contains("縮毛矯正・パーマの履歴が新しいため")));
    }

    @Test
    void analyze_rankE_highDamageAndRecentBleachAndPerm() {
        // damage=4 with recent bleach and perm histories lowers the score into rank E.
        List<HairInput.Treatment> history = List.of(
                new HairInput.Treatment("ブリーチ", TODAY.minusMonths(6), 1), // w=0.7, recentBleach=1
                new HairInput.Treatment("パーマ", TODAY.minusMonths(2), 1)    // w=1.0, recentPerm=true
        );
        HairInput in = new HairInput("観察", "普通", "直毛", 4, history);
        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("E", res.get("rank"));
        assertEquals("強いダメージ", res.get("rankLabel"));

        @SuppressWarnings("unchecked")
        List<String> cautions = (List<String>) res.get("cautions");
        assertTrue(cautions.stream().anyMatch(s -> s.contains("直近1年以内にブリーチの履歴があるため")));
        assertTrue(cautions.stream().anyMatch(s -> s.contains("ダメージが強いため")));
        assertTrue(cautions.stream().anyMatch(s -> s.contains("縮毛矯正・パーマの履歴が新しいため")));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> roadmap = (List<Map<String, Object>>) res.get("roadmap");
        assertTrue(roadmap.get(0).get("t").toString().contains("ダメージケア"));
    }

    @Test
    void analyze_rankD_withOlderBleachAndPermHistory() {
        List<HairInput.Treatment> history = List.of(
                new HairInput.Treatment("ブリーチ", TODAY.minusMonths(18), 1),
                new HairInput.Treatment("縮毛矯正", TODAY.minusMonths(18), 1),
                new HairInput.Treatment("トリートメント", TODAY.minusMonths(18), 3)
        );
        HairInput in = new HairInput("観察", "普通", "直毛", 4, history);

        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("D", res.get("rank"));
        assertTrue(res.get("explanation").toString().contains("まずはトリートメント"));
    }

    @Test
    void analyze_rankE_defaultDamageBranchAndZeroBleachMessage() {
        // damage=0 (switch default -> 24) + ブリーチ履歴で idx=4 (rank=E)
        List<HairInput.Treatment> history = List.of(
                new HairInput.Treatment("ブリーチ", TODAY.minusMonths(1), 2)
        );
        HairInput in = new HairInput("観察", "普通", "直毛", 0, history);
        Map<String, Object> res = RuleBasedHairAnalyzer.analyze(in, TODAY);

        assertEquals("E", res.get("rank"));
        assertEquals("強いダメージ", res.get("rankLabel"));
        assertEquals(8, res.get("score"));

        @SuppressWarnings("unchecked")
        Map<String, Object> bleach = (Map<String, Object>) res.get("bleach");
        assertEquals(0, bleach.get("maxTimes"));
        assertEquals(0, bleach.get("intervalWeeks"));
        assertTrue(bleach.get("note").toString().contains("ブリーチは避けることをおすすめします"));
    }
}