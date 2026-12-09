package jp.hairia.counseling.service;

/**
 * カラー分析の入力（検証済み）。hex は希望色の #RRGGBB（なければ null）。
 * hairRank / hairBleachMax は、同じお客様の髪質分析の結果があるときだけ入る。
 */
public record ColorInput(String name, String hex, String style, String goal, String current,
                         HairInput hair, String hairRank, Integer hairBleachMax) {
}
