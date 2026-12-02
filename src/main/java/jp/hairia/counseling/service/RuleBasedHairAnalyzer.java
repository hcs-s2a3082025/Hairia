package jp.hairia.counseling.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ルールベースの髪質分析。AIが使えないとき（APIキー未設定・通信エラー）の代替であり、
 * AIの結果が欠けた項目の補完にも使う。結果は参考情報で、最終判断は美容師が行う。
 */
public final class RuleBasedHairAnalyzer {
    public static final String[] LABEL = {"健康", "良好", "注意が必要", "要ケア", "強いダメージ"};
    private static final int[] BLEACH_BY_RANK = {3, 2, 1, 0, 0};

    private RuleBasedHairAnalyzer() {
    }

    public static Map<String, Object> analyze(HairInput in, LocalDate today) {
        double score = switch (in.damage()) {
            case 1 -> 90;
            case 2 -> 76;
            case 3 -> 58;
            case 4 -> 40;
            default -> 24;
        };
        if ("細い".equals(in.thickness())) {
            score -= 5;
        } else if ("太い".equals(in.thickness())) {
            score += 3;
        }
        int recentBleach = 0;
        boolean recentPerm = false;
        for (HairInput.Treatment t : in.history()) {
            double w = recency(t.date(), today);
            switch (t.type()) {
                case "ブリーチ" -> {
                    score -= 8 * t.count() * w;
                    if (w >= 0.7) {
                        recentBleach += t.count();
                    }
                }
                case "縮毛矯正" -> {
                    score -= 6 * t.count() * w;
                    recentPerm |= w >= 0.7;
                }
                case "パーマ" -> {
                    score -= 4 * t.count() * w;
                    recentPerm |= w >= 0.7;
                }
                case "カラー" -> score -= 2 * t.count() * w;
                case "トリートメント" -> score += Math.min(t.count(), 3) * w;
                default -> {
                }
            }
        }
        score = Math.max(5, Math.min(98, score));
        int idx = score >= 80 ? 0 : score >= 65 ? 1 : score >= 50 ? 2 : score >= 35 ? 3 : 4;
        String rank = String.valueOf((char) ('A' + idx));

        int maxBleach = Math.max(0, BLEACH_BY_RANK[idx] - recentBleach);
        if ("細い".equals(in.thickness()) && maxBleach > 1) {
            maxBleach--;
        }
        int interval = maxBleach == 0 ? 0 : idx <= 1 ? 4 : 6;

        List<String> cautions = new ArrayList<>();
        if (recentBleach > 0) {
            cautions.add("直近1年以内にブリーチの履歴があるため、毛先の切れ毛や色ムラに注意してください。");
        }
        if (in.damage() >= 4) {
            cautions.add("ダメージが強いため、薬剤の放置時間を短くする・根元のみの施術にするなど、負担を減らす工夫が必要です。");
        }
        if (recentPerm) {
            cautions.add("縮毛矯正・パーマの履歴が新しいため、ブリーチを同時期に行うのは避けてください。");
        }
        if (cautions.isEmpty()) {
            cautions.add("大きな注意点は見当たりませんが、施術前に毛束テストで薬剤への反応を確認してください。");
        }

        Map<String, Object> bleach = new LinkedHashMap<>();
        bleach.put("maxTimes", maxBleach);
        bleach.put("intervalWeeks", interval);
        bleach.put("note", maxBleach == 0
                ? "現在の状態では、ブリーチは避けることをおすすめします。まずはケアで髪を整えてください。"
                : "髪を保てる範囲の目安は" + maxBleach + "回までです。間隔は" + interval + "週間以上あけ、毎回の状態を確認してください。");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source", "rule");
        out.put("model", "rule-v1");
        out.put("rank", rank);
        out.put("rankLabel", LABEL[idx]);
        out.put("score", (int) Math.round(score));
        out.put("summary", "髪の状態はランク" + rank + "（" + LABEL[idx] + "）です。ダメージは" + in.damage() + "/5、髪は" + in.thickness() + "・" + in.curl() + "です。");
        out.put("explanation", explanation(idx));
        out.put("bleach", bleach);
        out.put("colors", colors(idx, maxBleach));
        out.put("care", care(idx));
        out.put("cautions", cautions);
        out.put("uncertainty", List.of(
                "髪の内部（水分量・タンパク質の状態）は、写真や入力だけでは確定できません。触診で確認してください。",
                "施術履歴は申告ベースのため、実際の薬剤・回数と異なる可能性があります。",
                "施術前に毛束テストで、薬剤への反応を確認してください。"));
        out.put("roadmap", roadmap(idx));
        return out;
    }

    private static double recency(LocalDate date, LocalDate today) {
        if (date == null) {
            return 0.8;
        }
        long months = ChronoUnit.MONTHS.between(date, today);
        return months <= 3 ? 1.0 : months <= 12 ? 0.7 : 0.4;
    }

    private static String explanation(int idx) {
        return switch (idx) {
            case 0 -> "ダメージが少なく、ヘアカラーやブリーチにも比較的余裕のある状態です。施術後のケアで状態を保ちましょう。";
            case 1 -> "全体的に良好です。ヘアカラーは問題なく楽しめますが、ブリーチを重ねる場合は間隔と毎回の状態確認が大切です。";
            case 2 -> "ダメージが出始めています。ヘアカラーは可能ですが、ブリーチは回数を抑え、ケアを併用しながら進めるのが安心です。";
            case 3 -> "ダメージが強めです。明るくする施術は負担が大きいため、まずはトリートメントなどのケアで髪を整えることを優先してください。";
            default -> "強いダメージがあります。高負荷な施術（ブリーチ・縮毛矯正など）は避け、毛先のカットとケアで状態の回復を優先してください。";
        };
    }

    private static List<Map<String, Object>> colors(int idx, int maxBleach) {
        Object[][] defs = {
                {"ナチュラルブラウン", 0}, {"アッシュブラウン", 0}, {"ベージュブラウン", 0},
                {"ミルクティーベージュ", 1}, {"アッシュグレー", 2}, {"ハイトーンブロンド", 3}};
        List<Map<String, Object>> list = new ArrayList<>();
        for (Object[] d : defs) {
            int need = (Integer) d[1];
            String level;
            String reason;
            if (need == 0) {
                level = idx <= 2 ? "easy" : "conditional";
                reason = idx <= 2 ? "ブリーチなしで染められる、負担の小さい色です。" : "ブリーチは不要ですが、ダメージが強いため放置時間を短くするなど配慮が必要です。";
            } else if (maxBleach >= need) {
                level = idx <= 1 ? "easy" : "conditional";
                reason = need + "回のブリーチが必要です。目安の範囲内ですが、毎回髪の状態を確認しながら進めてください。";
            } else {
                level = "hard";
                reason = need + "回のブリーチが必要ですが、現在の状態では目安（" + maxBleach + "回）を超えるため、ケアを重ねてから検討してください。";
            }
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("name", d[0]);
            c.put("level", level);
            c.put("needsBleach", need > 0);
            c.put("reason", reason);
            list.add(c);
        }
        return list;
    }

    private static List<String> care(int idx) {
        return idx <= 1
                ? List.of("週1〜2回のトリートメントで、ツヤと手触りを保つ。", "ドライヤーの前にアウトバストリートメントを使う。")
                : List.of("サロンで補修系トリートメントを定期的に行う。", "洗い流さないトリートメントを毎日使い、アイロンの温度は低めにする。", "毛先のカットで、傷んだ部分を少しずつ整える。");
    }

    private static List<Map<String, String>> roadmap(int idx) {
        List<Map<String, String>> l = new ArrayList<>();
        if (idx >= 3) {
            l.add(step("今回", "ダメージケア（トリートメント）を優先", "手触りと強度の回復", "明るくする施術は控える"));
            l.add(step("約4週間後", "状態の再確認とケアの継続", "ダメージの進行を止める", "状態次第でカラーを検討"));
            l.add(step("約3か月後", "毛先カット＋ケア", "傷んだ部分を整える", "ブリーチはその後に検討"));
        } else {
            l.add(step("今回", "ケアを併用したカラー施術", "希望の色味に近づく", "髪の状態を見て当日調整"));
            l.add(step("約6週間後", "トリートメント＋根元リタッチ", "手触り・ツヤの維持", "ホームケアを併用"));
            l.add(step("約3か月後", "カット＋色味の再調整", "形と色の再調整", "状態により内容は変更可"));
        }
        return l;
    }

    private static Map<String, String> step(String w, String t, String e, String n) {
        return Map.of("w", w, "t", t, "e", e, "n", n);
    }
}
