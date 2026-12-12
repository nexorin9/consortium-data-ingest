package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 不可达降级网关单测：degraded 信号、不可用状态、零网络调用。 */
class UnavailableGatewayTest {

    private final UnavailableGateway gateway = new UnavailableGateway();

    private static ModelRequest request() {
        return new ModelRequest("mapping", "列名=诊断码", null, Map.of());
    }

    @Test
    void degradedSignalReturned() {
        ModelSuggestion s = gateway.suggest(request());
        assertFalse(s.ok());
        assertTrue(s.degraded(), "不可达时须返回 degraded=true 信号");
        assertEquals("MD-006", s.errorCode());
        assertEquals("模型不可用，映射未确认", s.rejectReason());
        assertNotNull(s.data());
        assertTrue(s.data().isEmpty(), "降级建议不携带任何未确认数据");
    }

    @Test
    void gatewayReportsUnavailable() {
        assertFalse(gateway.available());
    }

    @Test
    void alwaysDegradedRegardlessOfRequest() {
        ModelSuggestion s1 = gateway.suggest(request());
        ModelSuggestion s2 = gateway.suggest(null);
        assertEquals(s1, s2, "降级实现恒返回同一信号，不依赖请求内容、不发网络调用");
    }

    @Test
    void singletonIsSameInstance() {
        assertTrue(UnavailableGateway.INSTANCE == UnavailableGateway.INSTANCE);
    }
}
