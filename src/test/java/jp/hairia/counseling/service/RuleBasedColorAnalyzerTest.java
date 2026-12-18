package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RuleBasedColorAnalyzerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    private HairInput hair(int damage, int bleachCount, boolean permed, boolean straightened) {
        List<HairInput.Treatment> history = new java.util.ArrayList<>();
        if (bleachCount > 0) {
            history.add(new HairInput.Treatment("ブリーチ", TODAY.minusMonths(2), bleachCount));
        }
        if (permed) {
            history.add(new HairInput.Treatment("パーマ", TODAY.minusMonths(3), 1));
        }
        if (straightened) {
            history.add(new HairInput.Treatment("縮毛矯正", TODAY.minusMonths(4), 1));
        }
        return new HairInput("", "普通", "直毛", damage, history);
    }

    @Test
    void paletteHexAndLightness_knownAndFallbackColors() {
        assertEquals("#6b4a3a", RuleBasedColorAnalyzer.paletteHex("ナチュラルブラウン"));
        assertEquals("#7a6a63", RuleBasedColorAnalyzer.paletteHex("未登録カラー名"));

        assertTrue(RuleBasedColorAnalyzer.lightness("#000000") == 0.0);
        assertTrue(RuleBasedColorAnalyzer.lightness("#ffffff") == 1.0);
    }

    @Test
    void analyze_neededZero_noBleachLowDamageAndHighDamageRank() {
        // needed == 0, damage = 1 (dLevel = low)
        ColorInput inLow = new ColorInput("ナチュラルブラウン", null, "", "", "黒髪（未施術）",
                hair(1, 0, false, false), null, null);
        Map<String, Object> resLow = RuleBasedColorAnalyzer.analyze(inLow, TODAY);
        assertEquals(0, resLow.get("bleachTimes"));
        assertEquals(1, resLow.get("sessions"));
        @SuppressWarnings("unchecked")
        Map<String, Object> dmgLow = (Map<String, Object>) resLow.get("damageImpact");
        assertEquals("low", dmgLow.get("level"));

        // needed == 0 だが髪質ランクが低め（idx > 3 になる状態）で level = 1 (idx <= 3 ? 0 : 1) を通す
        ColorInput inHighDamage = new ColorInput("ナチュラルブラウン", "#6b4a3a", "", "", "黒髪（未施術）",
                hair(5, 3, true, true), "E", 0);
        Map<String, Object> resHigh = RuleBasedColorAnalyzer.analyze(inHighDamage, TODAY);
        assertEquals(0, resHigh.get("bleachTimes"));
        assertEquals("B", resHigh.get("feasibility"));
        @SuppressWarnings("unchecked")
        Map<String, Object> dmgHigh = (Map<String, Object>) resHigh.get("damageImpact");
        assertEquals("high", dmgHigh.get("level"));
    }

    @Test
    void analyze_neededWithinTolerance_singleAndMultipleBleaches() {
        // needed = 1 (ミルクティーベージュ - 黒髪 credit 0), damage = 3 (dLevel = medium)
        ColorInput oneBleach = new ColorInput("ミルクティーベージュ", null, "", "", "黒髪（未施術）",
                hair(3, 0, false, false), "A", 2);
        Map<String, Object> resOne = RuleBasedColorAnalyzer.analyze(oneBleach, TODAY);
        assertEquals(1, resOne.get("bleachTimes"));
        assertEquals(1, resOne.get("sessions"));
        @SuppressWarnings("unchecked")
        Map<String, Object> dmgMed = (Map<String, Object>) resOne.get("damageImpact");
        assertEquals("medium", dmgMed.get("level"));

        // needed = 2 (アッシュグレー - 黒髪 credit 0), hairBleachMax = 3 で tol 制限を通す
        ColorInput twoBleaches = new ColorInput("アッシュグレー", null, "", "", "黒髪（未施術）",
                hair(2, 0, false, false), "A", 3);
        Map<String, Object> resTwo = RuleBasedColorAnalyzer.analyze(twoBleaches, TODAY);
        assertEquals(2, resTwo.get("bleachTimes"));
        assertEquals(2, resTwo.get("sessions"));
    }

    @Test
    void analyze_neededExceedsTolerance_notHardAndHardBranches() {
        // needed = 3 (ハイトーンブロンド), tol を 2 にして needed > tol かつ hard = false (needed <= tol + 1)
        ColorInput overByOne = new ColorInput("ハイトーンブロンド", null, "", "", "黒髪（未施術）",
                hair(2, 0, false, false), "A", 2);
        Map<String, Object> resOverOne = RuleBasedColorAnalyzer.analyze(overByOne, TODAY);
        assertEquals(3, resOverOne.get("bleachTimes"));
        assertEquals("C", resOverOne.get("feasibility"));
        @SuppressWarnings("unchecked")
        List<String> cautionsNotHard = (List<String>) resOverOne.get("cautions");
        assertFalse(cautionsNotHard.get(0).contains("大きく超えています"));

        // needed = 3, tol を 0 にして hard = true (needed > tol + 1) と tol == 0 の process 分岐を通す
        ColorInput hardCase = new ColorInput("ハイトーンブロンド", null, "", "", "黒髪（未施術）",
                hair(4, 1, true, false), "D", 0);
        Map<String, Object> resHard = RuleBasedColorAnalyzer.analyze(hardCase, TODAY);
        assertEquals(3, resHard.get("bleachTimes"));
        assertEquals("C", resHard.get("feasibility"));
        @SuppressWarnings("unchecked")
        List<String> cautionsHard = (List<String>) resHard.get("cautions");
        assertTrue(cautionsHard.get(0).contains("大きく超えています"));

        // needed = 3, tol = 1 にして hard = true かつ tol > 0 の process 分岐を通す
        ColorInput hardWithTol1 = new ColorInput("ハイトーンブロンド", null, "", "", "黒髪（未施術）",
                hair(3, 0, false, false), "B", 1);
        Map<String, Object> resHardTol1 = RuleBasedColorAnalyzer.analyze(hardWithTol1, TODAY);
        assertEquals("C", resHardTol1.get("feasibility"));
    }

    @Test
    void analyze_customHexLightnessBranches_andCreditApplied() {
        // 明るめの茶（credit = 1）＋カスタム HEX（明度 > 0.72 -> need = 3 -> needed = 2）
        ColorInput customBright = new ColorInput("オリジナルカラー", "#f5f5f5", "", "", "明るめの茶",
                hair(2, 0, false, false), null, null);
        Map<String, Object> resBright = RuleBasedColorAnalyzer.analyze(customBright, TODAY);
        assertEquals(2, resBright.get("bleachTimes"));

        // 明度 0.62〜0.72 -> need = 2, 明度 0.5〜0.62 -> need = 1, 明度 <= 0.5 -> need = 0
        ColorInput mid1 = new ColorInput("カスタム中1", "#b8b8b8", "", "", "不明",
                hair(2, 0, false, false), null, null);
        assertNotNull(RuleBasedColorAnalyzer.analyze(mid1, TODAY).get("expectedHex"));

        ColorInput mid2 = new ColorInput("カスタム中2", "#969696", "", "", "不明",
                hair(2, 0, false, false), null, null);
        assertNotNull(RuleBasedColorAnalyzer.analyze(mid2, TODAY).get("expectedHex"));

        ColorInput mid3 = new ColorInput("カスタム中3", "#b0b0b0", "", "", "不明",
                hair(2, 0, false, false), null, null);
        assertEquals(2, RuleBasedColorAnalyzer.analyze(mid3, TODAY).get("bleachTimes"));

        ColorInput dark = new ColorInput("カスタム暗", "#404040", "", "", "不明",
                hair(2, 0, false, false), null, null);
        assertEquals(0, RuleBasedColorAnalyzer.analyze(dark, TODAY).get("bleachTimes"));
    }
}