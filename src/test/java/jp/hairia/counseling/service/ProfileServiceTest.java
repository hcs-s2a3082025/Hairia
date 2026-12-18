package jp.hairia.counseling.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.config.Tokens;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.notification.service.NotificationService;
import jp.hairia.system.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProfileServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuditService audit = mock(AuditService.class);
    private final NotificationService notify = mock(NotificationService.class);
    private final ProfileService service = new ProfileService(jdbc, audit);
    private final CurrentUser customer = new CurrentUser(10L, "CUSTOMER", 30L);
    private final CurrentUser stylist = new CurrentUser(11L, "HAIRDRESSER", 20L);
    private final CurrentUser salon = new CurrentUser(12L, "SALON", 3L);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "notify", notify);
    }

    @Test
    void meReturnsTheMatchingRoleProfile() {
        Map<String, Object> row = Map.of("id", 1L, "n", "user");
        when(jdbc.queryForMap(contains("from salons s"), eq(12L))).thenReturn(row);
        when(jdbc.queryForMap(contains("from hairdressers h"), eq(11L))).thenReturn(row);
        when(jdbc.queryForMap(contains("from customers c"), eq(10L))).thenReturn(row);

        assertEquals(row, service.me(salon));
        assertEquals(row, service.me(stylist));
        assertEquals(row, service.me(customer));
    }

    @Test
    void updateMeValidatesAvatarAndHandlesSalonAndStylistChanges() {
        assertThrows(ApiException.class, () -> service.updateMe(salon, Map.of("av", "not-an-image")));
        String image = "data:image/png;base64,AAAA";
        service.updateMe(salon, Map.of("name", "店舗", "av", image));
        verify(jdbc).update(contains("update salons"), eq("店舗"), isNull(), isNull(), eq(image), eq(3L));

        service.updateMe(stylist, Map.of("name", "美容師", "gender", "女性"));
        verify(jdbc).update(contains("update hairdressers set display_name"), eq("美容師"), eq("女性"), isNull(), eq(20L));

        service.updateMe(stylist, Map.of("salonId", "not-a-number"));
        verify(jdbc).update("update hairdressers set salon_id = ? where hairdresser_id = ?", null, 20L);
    }

    @Test
    void updateMeValidatesStylistSalonAssignment() {
        when(jdbc.queryForObject("select count(*) from salons where salon_id = ?", Integer.class, 99L))
                .thenReturn(0);
        ApiException missing = assertThrows(ApiException.class, () -> service.updateMe(stylist, Map.of("salonId", 99L)));
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatus());

        when(jdbc.queryForObject("select count(*) from salons where salon_id = ?", Integer.class, 98L))
                .thenReturn(null);
        assertThrows(ApiException.class, () -> service.updateMe(stylist, Map.of("salonId", 98L)));

        when(jdbc.queryForObject("select count(*) from salons where salon_id = ?", Integer.class, 97L))
                .thenReturn(1);
        service.updateMe(stylist, Map.of("salonId", 97L));
        verify(jdbc).update("update hairdressers set salon_id = ? where hairdresser_id = ?", 97L, 20L);
    }

    @Test
    void updateMeHandlesCustomerBirthDatesAndConsentFlags() {
        Map<String, Object> noDate = Map.of("name", "顧客", "cons", true, "aiOk", false, "ext", true);
        service.updateMe(customer, noDate);
        Map<String, Object> nullDate = new HashMap<>();
        nullDate.put("birthDate", null);
        service.updateMe(customer, nullDate);
        service.updateMe(customer, Map.of("birthDate", ""));
        service.updateMe(customer, Map.of("av", ""));

        ApiException invalid = assertThrows(ApiException.class, () ->
                service.updateMe(customer, Map.of("birthDate", "not-a-date")));
        assertEquals(HttpStatus.BAD_REQUEST, invalid.getStatus());
        ApiException future = assertThrows(ApiException.class, () ->
                service.updateMe(customer, Map.of("birthDate", "2999-01-01")));
        assertEquals(HttpStatus.BAD_REQUEST, future.getStatus());

        service.updateMe(customer, Map.of("birthDate", "1990-01-02", "av", "data:image/jpeg;base64,AAA="));
        verify(jdbc, times(5)).update(contains("update customers set display_name"), any(Object[].class));
    }

    @Test
    void customersAndHairdressersSelectRowsByRole() {
        List<Map<String, Object>> rows = List.of(Map.of("id", 1L));
        when(jdbc.queryForList(contains("from customers c"), any(Object[].class))).thenReturn(rows);
        when(jdbc.queryForList(contains("from hairdressers h"), any(Object[].class))).thenReturn(rows);

        assertEquals(rows, service.customers(stylist));
        assertEquals(rows, service.customers(customer));
        assertEquals(rows, service.hairdressers(stylist));
        assertEquals(rows, service.hairdressers(customer));
    }

    @Test
    void requireLinkAndConsentsRejectNullAndFalseValues() {
        when(jdbc.queryForObject(contains("select count(*) from customer_links"), eq(Integer.class), eq(20L), eq(30L)))
                .thenReturn(null, 0, 1);
        assertThrows(ApiException.class, () -> service.requireLink(20L, 30L));
        assertThrows(ApiException.class, () -> service.requireLink(20L, 30L));
        service.requireLink(20L, 30L);

        when(jdbc.queryForObject(contains("select consent_share"), eq(Boolean.class), eq(30L)))
                .thenReturn(null, false, true);
        assertThrows(ApiException.class, () -> service.requireConsent(30L));
        assertThrows(ApiException.class, () -> service.requireConsent(30L));
        service.requireConsent(30L);

        when(jdbc.queryForObject(contains("select consent_ai"), eq(Boolean.class), eq(30L)))
                .thenReturn(false, true);
        assertThrows(ApiException.class, () -> service.requireAiConsent(30L));
        service.requireAiConsent(30L);
    }

    @Test
    void createQrRequiresStylistAndReturnsOneTimeCode() {
        assertThrows(ApiException.class, () -> service.createQr(customer));
        String code = service.createQr(stylist);

        assertEquals(8, code.length());
        verify(jdbc).update(startsWith("insert into qr_codes"), eq(20L), eq(Tokens.sha256(code)));
    }

    @Test
    void redeemQrRejectsStaffAndInvalidOrExpiredCodes() {
        assertThrows(ApiException.class, () -> service.redeemQr(stylist, "ABCD1234"));
        when(jdbc.queryForList(startsWith("select qr_code_id"), any(Object[].class))).thenReturn(List.of());
        ApiException ex = assertThrows(ApiException.class, () -> service.redeemQr(customer, "invalid"));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void redeemQrReusesExistingLinkAndCreatesChatRoom() {
        when(jdbc.queryForList(startsWith("select qr_code_id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("qr_code_id", 5L, "hairdresser_id", 20L)));
        when(jdbc.queryForList(startsWith("select link_id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("link_id", 7L)));

        service.redeemQr(customer, " abcd1234 ");

        verify(jdbc).update(startsWith("update qr_codes"), eq(5L));
        verify(jdbc).update(startsWith("insert into chat_rooms"), eq(7L), eq(7L));
        verify(audit).log(10L, "美容師と連携");
        verify(notify).toPartner(customer, 20L, "LINK", "新しいお客様と連携しました", "");
    }

    @Test
    void redeemQrCreatesNewLinkWhenNoneExists() {
        when(jdbc.queryForList(startsWith("select qr_code_id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("qr_code_id", 5L, "hairdresser_id", 20L)));
        when(jdbc.queryForList(startsWith("select link_id"), any(Object[].class))).thenReturn(List.of());
        when(jdbc.queryForObject(startsWith("insert into customer_links"), eq(Long.class), eq(20L), eq(30L)))
                .thenReturn(8L);

        service.redeemQr(customer, "ABCD1234");

        verify(jdbc).update(startsWith("insert into chat_rooms"), eq(8L), eq(8L));
    }

    @Test
    void endLinkChecksOwnerAndExistingLink() {
        assertThrows(ApiException.class, () -> service.endLink(stylist, 20L));
        when(jdbc.update(startsWith("update customer_links"), eq(20L), eq(30L))).thenReturn(0, 1);
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class, () -> service.endLink(customer, 20L)).getStatus());

        service.endLink(customer, 20L);
        verify(audit).log(10L, "美容師との連携を解除");
        verify(notify).toPartner(customer, 20L, "LINK", "お客様が連携を解除しました", "");
    }

    @Test
    void withdrawEndsAccountSessionsAndRoleSpecificLinks() {
        service.withdraw(stylist);
        service.withdraw(customer);

        verify(jdbc).update("update customer_links set link_status = 'ENDED' where hairdresser_id = ?", 20L);
        verify(jdbc).update("update customer_links set link_status = 'ENDED' where customer_id = ?", 30L);
        verify(audit).log(11L, "退会");
        verify(audit).log(10L, "退会");
    }
}
