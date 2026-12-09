package jp.hairia.counseling.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ルールベースのカラー分析。AIが使えないとき（キー未設定・通信エラー・同意なし）の代替であり、
 * AIの結果が欠けた項目の補完にも使う。結果は参考情報で、最終判断は美容師が行う。
 */
public final class RuleBasedColorAnalyzer {
    public static final String[] LABEL = {"実現しやすい", "条件付きで可能", "段階的な施術が必要"};
    public static final List<String> CURRENT = List.of("黒髪（未施術）", "暗めの茶", "明るめの茶", "ブリーチ1回済み", "ブリーチ2回以上", "不明");
    private static final int[] CREDIT = {0, 0, 1, 1, 2, 0};

    /** name, hex, 必要なブリーチ回数（黒髪から）。 */
    private static final Object[][] PALETTE = {
            {"ナチュラルブラウン", "#6b4a3a", 0}, {"アッシュブラウン", "#7a6a63", 0}, {"ベージュブラウン", "#a07e63", 0},
            {"ミルクティーベージュ", "#c9ad98", 1}, {"ピンクベージュ", "#d4a7a2", 1}, {"アッシュグレー", "#9a9aa0", 2},
            {"ハイトーンブロンド", "#e8d5a8", 3}, {"オレンジブラウン", "#b0653a", 0}, {"ラベンダーアッシュ", "#a99bb8", 2},
            {"ブルーブラック", "#2a3446", 0}, {"モカブラウン", "#5a4034", 0}, {"レッドブラウン", "#8a3b32", 0}};

    private RuleBasedColorAnalyzer() {
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> analyze(ColorInput in, LocalDate today) {
        Map<String, Object> hairRes = RuleBasedHairAnalyzer.analyze(in.hair(), today);
        String rank = (String) hairRes.get("rank");
        int idx = rank.charAt(0) - 'A';
        int tol = (Integer) ((Map<?, ?>) hairRes.get("bleach")).get("maxTimes");
        if (in.hairBleachMax() != null) {
            tol = Math.min(tol, Math.max(0, in.hairBleachMax()));   // 慎重な方を採用
        }
        int interval = tol == 0 || idx <= 1 ? 4 : 6;

        String hex = in.hex() != null ? in.hex() : paletteHex(in.name());
        int need = needFor(in.name(), hex);
        int credit = CREDIT[Math.max(0, CURRENT.indexOf(in.current()))];
        int needed = Math.max(0, need - credit);

        int level = needed == 0 ? (idx <= 3 ? 0 : 1) : needed <= tol ? (idx <= 1 && needed <= 1 ? 0 : 1) : 2;   // ブリーチ2回以上は、最高でも「条件付き」
        boolean hard = needed > tol + 1;
        int sessions = needed == 0 ? 1 : needed <= tol ? Math.max(1, needed) : needed + 1;
        int totalWeeks = (sessions - 1) * interval + (needed > tol ? 2 : 0);
        String expected = needed <= tol ? hex : mix(hex, "#5a4034", Math.min(0.7, 0.25 * (needed - tol)));

        int dm = in.hair().damage();
        String dLevel = needed >= 2 || dm >= 4 ? "high" : needed == 1 || dm == 3 ? "medium" : "low";
        Map<String, Object> damage = new LinkedHashMap<>();
        damage.put("level", dLevel);
        damage.put("note", switch (dLevel) {
            case "high" -> "ブリーチの回数やダメージが大きく、髪への負担が高くなります。ケアを併用し、毎回状態を確認してください。";
            case "medium" -> "髪への負担は中程度です。施術前後のトリートメントでダメージを抑えましょう。";
            default -> "ブリーチなしで行えるため、髪への負担は小さめです。";
        });

        String name = in.name();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", "rule");
        out.put("model", "rule-v1");
        Map<String, Object> desired = new LinkedHashMap<>();
        desired.put("name", name);
        desired.put("hex", hex);
        out.put("desired", desired);
        out.put("feasibility", String.valueOf((char) ('A' + level)));
        out.put("feasibilityLabel", LABEL[level]);
        out.put("summary", summary(name, level, hard, needed, tol, rank));
        out.put("explanation", explanation(level, hard, needed, tol, rank, in.current()));
        out.put("bleachTimes", needed);
        out.put("sessions", sessions);
        out.put("totalWeeks", totalWeeks);
        out.put("expectedHex", expected);
        out.put("expectedTone", needed <= tol ? "希望の色味に近い仕上がりが期待できます。" : "希望より暗め・くすんだ色味になる見込みです。希望色に近づけるには、ケアを重ねて段階的に進める必要があります。");
        out.put("damageImpact", damage);
        out.put("process", process(name, needed, tol, interval));
        out.put("alternatives", alternatives(hex, tol, name));
        out.put("maintenance", needed > 0 ? "ブリーチを伴う色は色落ちが早いため、2〜3か月ごとのメンテナンスと、カラー用シャンプー・トリートメントを推奨します。"
                : "色持ちを保つため、カラー用シャンプーと週1回のトリートメントを推奨します。2〜3か月を目安にリタッチや色味の調整を行ってください。");
        List<String> cautions = new ArrayList<>((List<String>) hairRes.get("cautions"));
        if (hard) {
            cautions.add(0, "希望色に必要なブリーチ回数が、髪を保てる目安を大きく超えています。無理に1回で明るくしないでください。");
        }
        out.put("cautions", cautions);
        out.put("care", hairRes.get("care"));
        List<String> unc = new ArrayList<>((List<String>) hairRes.get("uncertainty"));
        unc.add("現在の髪色（根元と毛先の差・過去の染料の残り方）は申告ベースです。実際の色を確認してください。");
        out.put("uncertainty", unc);
        out.put("roadmap", roadmap(name, needed, tol, interval));
        return out;
    }

    private static String summary(String name, int level, boolean hard, int needed, int tol, String rank) {
        String head = "「" + name + "」は、現在の髪（髪質ランク" + rank + "）では「" + LABEL[level] + "」と見込まれます。";
        if (needed == 0) {
            return head + "ブリーチなしで施術できる色です。";
        }
        return head + "必要なブリーチは約" + needed + "回、髪を保てる目安は" + tol + "回までです" + (hard ? "（現状では難しい色です）。" : "。");
    }

    private static String explanation(int level, boolean hard, int needed, int tol, String rank, String current) {
        if (needed == 0) {
            return "この色は、現在の髪色（" + current + "）から、ブリーチをせずに染められます。ダメージを抑えながら、希望に近い発色が期待できます。";
        }
        if (needed <= tol) {
            return "この色には約" + needed + "回のブリーチが必要ですが、現在の髪の状態（ランク" + rank + "）では目安の範囲内です。間隔をあけ、毎回の状態を確認しながら進めれば実現できる見込みです。";
        }
        return hard
                ? "この色には約" + needed + "回のブリーチが必要ですが、現在の髪が耐えられる目安は" + tol + "回までです。現状では、希望どおりの色は難しいと考えられます。まずケアで髪を整えるか、近い雰囲気の代替カラーをおすすめします。"
                : "この色には約" + needed + "回のブリーチが必要で、髪が耐えられる目安（" + tol + "回）をわずかに超えます。ケアを挟みながら段階的に進めれば、近づけられる可能性があります。";
    }

    private static List<Map<String, Object>> process(String name, int needed, int tol, int interval) {
        List<Map<String, Object>> l = new ArrayList<>();
        if (needed == 0) {
            l.add(step("カラー施術（" + name + "）", "ブリーチなしで施術します。", 0));
        } else if (needed <= tol) {
            for (int k = 1; k <= needed; k++) {
                l.add(step("ブリーチ" + k + "回目", k == 1 ? "髪の状態を確認し、負担を抑えて明るくします。" : "前回の状態を確認してから行います。", k == 1 ? 0 : interval));
            }
            l.add(step("カラー施術（" + name + "）", "最後のブリーチと同日に、色味を入れて仕上げます。", 0));
        } else {
            l.add(step("ケアで髪を整える", "補修系のトリートメントで、髪の状態を整えます。", 0));
            if (tol > 0) {
                l.add(step("ブリーチ（" + tol + "回まで）", "髪の状態を確認しながら、無理のない範囲で明るくします。", 3));
            }
            l.add(step("到達できる範囲の色で仕上げ", "現状で実現できる色味に仕上げます。", tol > 0 ? interval : 3));
            l.add(step("追加のブリーチは再判断", "髪の状態が回復してから、さらに希望色へ近づけるか判断します。", 8));
        }
        return l;
    }

    private static Map<String, Object> step(String title, String detail, int afterWeeks) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", title);
        m.put("detail", detail);
        m.put("afterWeeks", afterWeeks);
        return m;
    }

    private static List<Map<String, Object>> alternatives(String hex, int tol, String name) {
        double target = lightness(hex);
        List<Object[]> cand = new ArrayList<>();
        for (Object[] p : PALETTE) {
            if ((Integer) p[2] <= tol && !p[0].equals(name)) {
                cand.add(p);
            }
        }
        cand.sort(Comparator.comparingDouble(p -> Math.abs(lightness((String) p[1]) - target)));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object[] p : cand.subList(0, Math.min(3, cand.size()))) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p[0]);
            m.put("hex", p[1]);
            m.put("reason", (Integer) p[2] == 0 ? "ブリーチなしで施術でき、近い明るさ・雰囲気です。" : "ブリーチ" + p[2] + "回で実現でき、近い雰囲気です。");
            out.add(m);
        }
        return out;
    }

    private static List<Map<String, String>> roadmap(String name, int needed, int tol, int interval) {
        List<Map<String, String>> l = new ArrayList<>();
        if (needed == 0) {
            l.add(Map.of("w", "今回", "t", "カラー（" + name + "）", "e", "希望の色味に近づく", "n", "髪の状態を見て当日調整"));
        } else if (needed <= tol) {
            l.add(Map.of("w", "今回", "t", "ブリーチ1回目" + (needed == 1 ? "＋カラー（" + name + "）" : ""), "e", "明るさのベースを作る", "n", "髪の状態を見て当日調整"));
            l.add(Map.of("w", "約" + interval + "週間後", "t", needed > 1 ? "ブリーチ2回目＋カラー（" + name + "）" : "トリートメント＋色味の調整", "e", "希望の色味に到達", "n", "間にホームケアを徹底"));
        } else {
            l.add(Map.of("w", "今回", "t", "ケア（補修トリートメント）", "e", "髪の強度を回復", "n", "明るくする施術は控える"));
            l.add(Map.of("w", "約3週間後", "t", "到達できる範囲のカラー", "e", "近い雰囲気に仕上がる", "n", "代替カラーも検討"));
        }
        l.add(Map.of("w", "約3か月後", "t", "メンテナンス（リタッチ・色味の調整）", "e", "色持ちの維持", "n", "状態により内容は変更可"));
        return l;
    }

    // ---- 色の計算 ----
    public static String paletteHex(String name) {
        for (Object[] p : PALETTE) {
            if (p[0].equals(name)) {
                return (String) p[1];
            }
        }
        return "#7a6a63";
    }

    /** 黒髪から希望色にするために必要なブリーチ回数の目安。 */
    private static int needFor(String name, String hex) {
        for (Object[] p : PALETTE) {
            if (p[0].equals(name)) {
                return (Integer) p[2];
            }
        }
        double l = lightness(hex);
        return l > 0.72 ? 3 : l > 0.62 ? 2 : l > 0.5 ? 1 : 0;
    }

    static double lightness(String hex) {
        int[] c = rgb(hex);
        return (Math.max(c[0], Math.max(c[1], c[2])) + Math.min(c[0], Math.min(c[1], c[2]))) / 510.0;
    }

    private static int[] rgb(String hex) {
        int n = Integer.parseInt(hex.substring(1), 16);
        return new int[]{(n >> 16) & 255, (n >> 8) & 255, n & 255};
    }

    private static String mix(String a, String b, double t) {
        int[] x = rgb(a), y = rgb(b);
        return String.format("#%02x%02x%02x", Math.round(x[0] + (y[0] - x[0]) * t), Math.round(x[1] + (y[1] - x[1]) * t), Math.round(x[2] + (y[2] - x[2]) * t));
    }
}
