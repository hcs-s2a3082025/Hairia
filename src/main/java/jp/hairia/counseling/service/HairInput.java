package jp.hairia.counseling.service;

import java.time.LocalDate;
import java.util.List;

/** ヘアーカウンセリングの入力（検証済み）。 */
public record HairInput(String photoText, String thickness, String curl, int damage, List<Treatment> history) {

    /** 施術履歴の1件（施術内容・年月日・回数）。date は不明なら null。 */
    public record Treatment(String type, LocalDate date, int count) {
    }
}
