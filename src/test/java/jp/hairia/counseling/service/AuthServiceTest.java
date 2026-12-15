package jp.hairia.auth.service;

import jp.hairia.common.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private BCryptPasswordEncoder enc;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(jdbc, enc);
    }

    @Test
    void signup_successWithDisplayName() {
        when(jdbc.queryForObject(startsWith("select count(*)"), eq(Integer.class), eq("user@example.com")))
                .thenReturn(0);
        when(enc.encode("password123")).thenReturn("$2a$encoded");
        when(jdbc.queryForObject(startsWith("insert into users"), eq(Long.class),
                eq("user@example.com"), eq("$2a$encoded")))
                .thenReturn(10L);
        when(jdbc.update(startsWith("insert into customers"), eq(10L), eq("山田太郎"))).thenReturn(1);
        when(jdbc.update(startsWith("insert into auth_sessions"), anyString(), eq(10L))).thenReturn(1);

        Map<String, Object> res = authService.signup(Map.of(
                "email", "User@Example.com",
                "password", "password123",
                "name", "山田太郎"
        ));

        assertNotNull(res.get("token"));
        verify(jdbc).update(startsWith("insert into customers"), eq(10L), eq("山田太郎"));
    }

    @Test
    void signup_successWithEmptyNameUsesEmail() {
        when(jdbc.queryForObject(startsWith("select count(*)"), eq(Integer.class), eq("user@example.com")))
                .thenReturn(null);
        when(enc.encode("password123")).thenReturn("$2a$encoded");
        when(jdbc.queryForObject(startsWith("insert into users"), eq(Long.class),
                eq("user@example.com"), eq("$2a$encoded")))
                .thenReturn(11L);

        Map<String, Object> res = authService.signup(Map.of(
                "email", "user@example.com",
                "password", "password123",
                "name", ""
        ));

        assertNotNull(res.get("token"));
        verify(jdbc).update(startsWith("insert into customers"), eq(11L), eq("user@example.com"));
    }

    @Test
    void signup_invalidEmailOrShortPassword_throwsBadRequest() {
        ApiException ex1 = assertThrows(ApiException.class, () ->
                authService.signup(Map.of("email", "invalid-email", "password", "password123", "name", "太郎")));
        assertEquals(HttpStatus.BAD_REQUEST, ex1.getStatus());

        ApiException ex2 = assertThrows(ApiException.class, () ->
                authService.signup(Map.of("email", "user@example.com", "password", "short", "name", "太郎")));
        assertEquals(HttpStatus.BAD_REQUEST, ex2.getStatus());
    }

    @Test
    void signup_duplicateEmail_throwsConflict() {
        when(jdbc.queryForObject(startsWith("select count(*)"), eq(Integer.class), eq("dup@example.com")))
                .thenReturn(1);

        ApiException ex = assertThrows(ApiException.class, () ->
                authService.signup(Map.of("email", "dup@example.com", "password", "password123", "name", "太郎")));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void login_success() {
        when(jdbc.queryForList(startsWith("select user_id"), eq("user@example.com")))
                .thenReturn(List.of(Map.of(
                        "user_id", 10L,
                        "password_hash", "$2a$hash",
                        "account_status", "ACTIVE"
                )));
        when(enc.matches("password123", "$2a$hash")).thenReturn(true);

        Map<String, Object> res = authService.login(Map.of("email", "USER@example.com", "password", "password123"));
        assertNotNull(res.get("token"));
        verify(jdbc).update(startsWith("insert into auth_sessions"), anyString(), eq(10L));
    }

    @Test
    void login_failures_throwUnauthorized() {
        // ユーザー不在
        when(jdbc.queryForList(startsWith("select user_id"), eq("none@example.com")))
                .thenReturn(List.of());
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiException.class, () ->
                authService.login(Map.of("email", "none@example.com", "password", "pw123456"))).getStatus());

        // パスワード不一致
        when(jdbc.queryForList(startsWith("select user_id"), eq("badpw@example.com")))
                .thenReturn(List.of(Map.of(
                        "user_id", 10L,
                        "password_hash", "$2a$hash",
                        "account_status", "ACTIVE"
                )));
        when(enc.matches("wrong", "$2a$hash")).thenReturn(false);
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiException.class, () ->
                authService.login(Map.of("email", "badpw@example.com", "password", "wrong"))).getStatus());

        // ステータス非ACTIVE
        when(jdbc.queryForList(startsWith("select user_id"), eq("locked@example.com")))
                .thenReturn(List.of(Map.of(
                        "user_id", 10L,
                        "password_hash", "$2a$hash",
                        "account_status", "SUSPENDED"
                )));
        when(enc.matches("password123", "$2a$hash")).thenReturn(true);
        assertEquals(HttpStatus.UNAUTHORIZED, assertThrows(ApiException.class, () ->
                authService.login(Map.of("email", "locked@example.com", "password", "password123"))).getStatus());
    }

    @Test
    void logout_handlesNullNonBearerAndBearer() {
        authService.logout(null);
        authService.logout("Basic abc");
        verifyNoInteractions(jdbc);

        authService.logout("Bearer sample-token");
        verify(jdbc).update(startsWith("delete from auth_sessions"), anyString());
    }

    @Test
    void requestReset_userNotFound_returnsOkOnly() {
        when(jdbc.queryForList(startsWith("select user_id from users"), eq("nobody@example.com")))
                .thenReturn(List.of());

        Map<String, Object> res = authService.requestReset(Map.of("email", "nobody@example.com"));
        assertEquals(Map.of("ok", true), res);
        verify(jdbc, never()).update(startsWith("insert into password_reset_tokens"), any(), any());
    }

    @Test
    void requestReset_userFound_showTokenFalseAndTrue() {
        when(jdbc.queryForList(startsWith("select user_id from users"), eq("active@example.com")))
                .thenReturn(List.of(Map.of("user_id", 20L)));

        Map<String, Object> resHidden = authService.requestReset(Map.of("email", "active@example.com"));
        assertEquals(Boolean.TRUE, resHidden.get("ok"));
        assertFalse(resHidden.containsKey("token"));

        ReflectionTestUtils.setField(authService, "showToken", true);
        Map<String, Object> resShown = authService.requestReset(Map.of("email", "active@example.com"));
        assertEquals(Boolean.TRUE, resShown.get("ok"));
        assertNotNull(resShown.get("token"));
    }

    @Test
    void confirmReset_success() {
        when(jdbc.queryForList(startsWith("select user_id from password_reset_tokens"), anyString()))
                .thenReturn(List.of(Map.of("user_id", 30L)));
        when(enc.encode("newpassword123")).thenReturn("$2a$new");

        assertDoesNotThrow(() -> authService.confirmReset(Map.of(
                "token", "valid-token",
                "password", "newpassword123"
        )));

        verify(jdbc).update(startsWith("update users set password_hash"), eq("$2a$new"), eq(30L));
        verify(jdbc).update(startsWith("update password_reset_tokens set used_at"), anyString());
        verify(jdbc).update(startsWith("delete from auth_sessions where user_id"), eq(30L));
    }

    @Test
    void confirmReset_invalidPasswordOrToken_throwsBadRequest() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                authService.confirmReset(Map.of("token", "tok", "password", "1234567"))).getStatus());

        when(jdbc.queryForList(startsWith("select user_id from password_reset_tokens"), anyString()))
                .thenReturn(List.of());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
                authService.confirmReset(Map.of("token", "expired-or-used", "password", "newpassword123"))).getStatus());
    }
}