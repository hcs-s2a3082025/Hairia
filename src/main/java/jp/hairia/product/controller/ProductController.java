package jp.hairia.product.controller;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.product.service.ProductService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/products")
public class ProductController {
    private final ProductService service;

    public ProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return service.list();
    }

    @PostMapping
    public Map<String, Object> add(@RequestAttribute("me") CurrentUser me, @RequestBody Map<String, Object> b) {
        return service.add(me, b);
    }
}
