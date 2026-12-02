package jp.hairia.customer.controller;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.customer.service.TreatmentHistoryService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TreatmentHistoryController {
    private final TreatmentHistoryService histories;

    public TreatmentHistoryController(TreatmentHistoryService histories) {
        this.histories = histories;
    }

    @GetMapping("/customers/{customerId}/treatment-histories")
    public List<Map<String, Object>> list(@RequestAttribute("me") CurrentUser me, @PathVariable long customerId) {
        return histories.list(me, customerId);
    }

    @PostMapping("/customers/{customerId}/treatment-histories")
    public Map<String, Object> create(@RequestAttribute("me") CurrentUser me, @PathVariable long customerId,
                                      @RequestBody Map<String, Object> body) {
        return Map.of("id", histories.create(me, customerId, body));
    }

    @DeleteMapping("/treatment-histories/{historyId}")
    public void delete(@RequestAttribute("me") CurrentUser me, @PathVariable long historyId) {
        histories.delete(me, historyId);
    }
}
