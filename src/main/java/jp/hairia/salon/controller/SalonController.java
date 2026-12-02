package jp.hairia.salon.controller;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.salon.service.SalonService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class SalonController {
    private final SalonService service;

    public SalonController(SalonService service) {
        this.service = service;
    }

    @GetMapping("/salons")
    public List<Map<String, Object>> salons() {
        return service.salons();
    }

    @GetMapping("/salon/stylists")
    public List<Map<String, Object>> stylists(@RequestAttribute("me") CurrentUser me) {
        return service.stylists(me);
    }

    @GetMapping("/salon/customers")
    public List<Map<String, Object>> customers(@RequestAttribute("me") CurrentUser me) {
        return service.customers(me);
    }

    @PostMapping("/salon/stylists")
    public void add(@RequestAttribute("me") CurrentUser me, @RequestBody Map<String, Object> b) {
        service.addStylist(me, b);
    }

    @PostMapping("/salon/stylists/{id}/remove")
    public void remove(@RequestAttribute("me") CurrentUser me, @PathVariable long id) {
        service.removeStylist(me, id);
    }
}
