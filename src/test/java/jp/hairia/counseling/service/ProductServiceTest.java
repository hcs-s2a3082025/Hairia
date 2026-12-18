package jp.hairia.counseling.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.product.service.ProductService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuditService audit = mock(AuditService.class);
    private final ProductService service = new ProductService(jdbc, audit);
    private final CurrentUser stylist = new CurrentUser(10L, "HAIRDRESSER", 20L);
    private final CurrentUser customer = new CurrentUser(11L, "CUSTOMER", 30L);

    @Test
    void listReturnsProducts() {
        List<Map<String, Object>> rows = List.of(Map.of("id", 1L, "name", "カラー"));
        when(jdbc.queryForList(contains("from treatment_products"))).thenReturn(rows);
        assertEquals(rows, service.list());
    }

    @Test
    void addValidatesRoleAndNameAndDefaultsUnknownType() {
        assertThrows(ApiException.class, () -> service.add(customer, Map.of("name", "カラー")));
        assertThrows(ApiException.class, () -> service.add(stylist, Map.of("name", "")));
        assertThrows(ApiException.class, () -> service.add(stylist, Map.of("name", "x".repeat(151))));

        when(jdbc.queryForObject(startsWith("insert into treatment_products"), eq(Long.class),
                eq("新製品"), isNull(), eq("OTHER"))).thenReturn(51L);
        assertEquals(Map.of("id", 51L), service.add(stylist, Map.of("name", "新製品", "type", "unknown")));
        verify(audit).log(10L, "カラー剤を追加: 新製品");
    }

    @Test
    void addPreservesSupportedTypeAndManufacturer() {
        when(jdbc.queryForObject(startsWith("insert into treatment_products"), eq(Long.class),
                eq("製品"), eq("メーカー"), eq("COLOR"))).thenReturn(52L);

        assertEquals(Map.of("id", 52L), service.add(stylist,
                Map.of("name", "製品", "maker", "メーカー", "type", "COLOR")));
    }
}
