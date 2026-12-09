package jp.hairia.counseling.controller;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.counseling.service.ColorAnalysisService;
import jp.hairia.counseling.service.CounselingService;
import jp.hairia.counseling.service.HairAnalysisService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/counselings")
public class CounselingController {
    private final CounselingService service;
    private final HairAnalysisService hair;
    private final ColorAnalysisService color;

    public CounselingController(CounselingService service, HairAnalysisService hair, ColorAnalysisService color) {
        this.service = service;
        this.hair = hair;
        this.color = color;
    }

    @PostMapping("/analysis")
    public Map<String, Object> analyze(@RequestAttribute("me") CurrentUser me, @RequestBody Map<String, Object> b) {
        return service.analyze(me, b);
    }

    /** ヘアーカウンセリング①: 写真から観察文を作る。 */
    @PostMapping("/photo-analysis")
    public Map<String, Object> photo(@RequestAttribute("me") CurrentUser me, @RequestBody Map<String, Object> b) {
        return hair.describePhoto(me, b);
    }

    /** ヘアーカウンセリング②: 髪の状態のランクとヘアカラーの分析。 */
    @PostMapping("/hair-analysis")
    public Map<String, Object> hairAnalysis(@RequestAttribute("me") CurrentUser me, @RequestBody Map<String, Object> b) {
        return hair.analyze(me, b);
    }

    /** ヘアーカウンセリング③: 希望カラーの実現可能性と施術計画。 */
    @PostMapping("/color-analysis")
    public Map<String, Object> colorAnalysis(@RequestAttribute("me") CurrentUser me, @RequestBody Map<String, Object> b) {
        return color.analyze(me, b);
    }
}
