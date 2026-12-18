package jp.hairia.common.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthInterceptorTest {
    @Test
    void missingMalformedAndUnknownTokensAreUnauthorized() throws Exception {
        JdbcTemplate jdbc = jdbcWithUsers(List.of());
        AuthInterceptor interceptor = new AuthInterceptor(jdbc);

        assertUnauthorized(interceptor, null);
        assertUnauthorized(interceptor, "Basic token");
        assertUnauthorized(interceptor, "Bearer unknown");
    }

    @Test
    void hairdresserCanContinueToRegularApiPath() throws Exception {
        CurrentUser hairdresser = new CurrentUser(10, "HAIRDRESSER", 20);
        MockHttpServletRequest request = request("/api/chat/messages", "Bearer valid");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AuthInterceptor interceptor = new AuthInterceptor(jdbcWithUsers(List.of(hairdresser)));

        assertTrue(interceptor.preHandle(request, response, new Object()));
        assertEquals(hairdresser, request.getAttribute("me"));
    }

    @Test
    void salonCanUseEveryAllowedApiPath() throws Exception {
        CurrentUser salon = new CurrentUser(11, "SALON", 30);
        for (String path : List.of(
                "/api/me",
                "/api/salon/stylists",
                "/api/audit",
                "/api/charts",
                "/api/charts/1",
                "/api/reservations",
                "/api/reservations/1"
        )) {
            MockHttpServletRequest request = request(path, "Bearer valid");
            MockHttpServletResponse response = new MockHttpServletResponse();
            AuthInterceptor interceptor = new AuthInterceptor(jdbcWithUsers(List.of(salon)));

            assertTrue(interceptor.preHandle(request, response, new Object()), path);
            assertEquals(salon, request.getAttribute("me"));
        }
    }

    @Test
    void salonIsForbiddenFromOtherApiPaths() throws Exception {
        CurrentUser salon = new CurrentUser(11, "SALON", 30);
        MockHttpServletRequest request = request("/api/products", "Bearer valid");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AuthInterceptor interceptor = new AuthInterceptor(jdbcWithUsers(List.of(salon)));

        assertFalse(interceptor.preHandle(request, response, new Object()));
        assertEquals(403, response.getStatus());
        assertEquals("application/json;charset=UTF-8", response.getContentType());
        assertEquals("{\"message\":\"店舗アカウントでは利用できません\"}", response.getContentAsString());
    }

    private static JdbcTemplate jdbcWithUsers(List<CurrentUser> users) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doAnswer(invocation -> {
            RowMapper<CurrentUser> mapper = invocation.getArgument(1);
            List<CurrentUser> mappedUsers = new ArrayList<>();
            for (CurrentUser user : users) {
                ResultSet row = mock(ResultSet.class);
                when(row.getLong(1)).thenReturn(user.userId());
                when(row.getString(2)).thenReturn(user.type());
                when(row.getLong(3)).thenReturn(user.profileId());
                mappedUsers.add(mapper.mapRow(row, mappedUsers.size()));
            }
            return mappedUsers;
        }).when(jdbc).<CurrentUser>query(anyString(), ArgumentMatchers.<RowMapper<CurrentUser>>any(), any(Object[].class));
        return jdbc;
    }

    private static MockHttpServletRequest request(String path, String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(path);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        return request;
    }

    private static void assertUnauthorized(AuthInterceptor interceptor, String authorization) throws Exception {
        MockHttpServletRequest request = request("/api/me", authorization);
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, new Object()));
        assertEquals(401, response.getStatus());
        assertEquals("application/json;charset=UTF-8", response.getContentType());
        assertEquals("{\"message\":\"ログインが必要です\"}", response.getContentAsString());
    }
}
