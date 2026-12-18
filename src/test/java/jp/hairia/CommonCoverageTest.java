package jp.hairia;

import jp.hairia.common.config.AuthInterceptor;
import jp.hairia.common.config.Tokens;
import jp.hairia.common.config.WebConfig;
import jp.hairia.common.exception.ApiException;
import jp.hairia.common.exception.GlobalExceptionHandler;
import jp.hairia.common.validation.Body;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

import java.nio.charset.StandardCharsets;
import java.security.Provider;
import java.security.Security;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class CommonCoverageTest {
    @Test
    void bodyHelpersHandleValidAndInvalidValues() {
        assertEquals("trimmed", Body.str(Map.of("value", "  trimmed  "), "value"));
        assertEquals("", Body.str(Map.of(), "value"));
        assertEquals("", Body.str(java.util.Collections.singletonMap("value", null), "value"));

        assertEquals("present", Body.opt(Map.of("value", "present"), "value"));
        assertNull(Body.opt(Map.of(), "value"));
        assertNull(Body.opt(java.util.Collections.singletonMap("value", null), "value"));

        assertEquals(Boolean.TRUE, Body.bool(Map.of("value", true), "value"));
        assertNull(Body.bool(Map.of("value", "true"), "value"));
        assertEquals(2.5, Body.num(Map.<String, Object>of("value", 2.5), "value", 4));
        assertEquals(4.0, Body.num(Map.<String, Object>of("value", "2.5"), "value", 4));

        assertEquals(9L, Body.id(Map.of("value", 9), "value"));
        assertEquals(9L, Body.id(Map.of("value", 9L), "value"));
        assertThrows(ApiException.class, () -> Body.id(Map.of("value", "9"), "value"));
        assertThrows(ApiException.class, () -> Body.id(Map.of(), "value"));

        String image = "data:image/png;base64,abc=";
        assertNull(Body.imageUri(null, 100));
        assertNull(Body.imageUri("  ", 100));
        assertEquals(image, Body.imageUri(image, 100));
        assertThrows(ApiException.class, () -> Body.imageUri(image, image.length() - 1));
        assertThrows(ApiException.class, () -> Body.imageUri("not-an-image", 100));
    }

    @Test
    void globalExceptionHandlerMapsApiAndUnreadableRequestErrors() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        var apiResponse = handler.api(new ApiException(HttpStatus.CONFLICT, "conflict"));
        assertEquals(HttpStatus.CONFLICT, apiResponse.getStatusCode());
        assertEquals(Map.of("message", "conflict"), apiResponse.getBody());

        var unreadableResponse = handler.unreadable(new HttpMessageNotReadableException(
                "invalid body", new MockHttpInputMessage("bad".getBytes(StandardCharsets.UTF_8))));
        assertEquals(HttpStatus.BAD_REQUEST, unreadableResponse.getStatusCode());
        assertEquals(Map.of("message", "リクエストの形式が正しくありません"), unreadableResponse.getBody());
    }

    @Test
    void webConfigRegistersAuthInterceptorAndCreatesPasswordEncoder() {
        AuthInterceptor auth = mock(AuthInterceptor.class);
        WebConfig config = new WebConfig(auth);
        InterceptorRegistry registry = new InterceptorRegistry();

        config.addInterceptors(registry);

        BCryptPasswordEncoder encoder = config.passwordEncoder();
        assertTrue(encoder.matches("password", encoder.encode("password")));
    }

    @Test
    void applicationMainDelegatesToSpringApplication() {
        String[] args = {"--spring.profiles.active=test"};
        try (var spring = mockStatic(SpringApplication.class)) {
            new HairiaApplication();
            HairiaApplication.main(args);

            spring.verify(() -> SpringApplication.run(HairiaApplication.class, args));
        }
    }

    @Test
    void tokenHashReportsUnavailableDigestAlgorithm() {
        Tokens.random(1);
        Provider[] providers = Security.getProviders();
        try {
            for (Provider provider : providers) {
                Security.removeProvider(provider.getName());
            }

            assertThrows(IllegalStateException.class, () -> Tokens.sha256("value"));
        } finally {
            for (int i = 0; i < providers.length; i++) {
                Security.insertProviderAt(providers[i], i + 1);
            }
        }
    }
}
