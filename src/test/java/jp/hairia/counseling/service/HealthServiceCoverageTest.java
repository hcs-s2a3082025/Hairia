package jp.hairia.counseling.service;

import jp.hairia.system.service.HealthService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HealthServiceCoverageTest {
    @Test
    void returnsUpStatus() {
        assertEquals("UP", new HealthService().getHealth().status());
    }
}
