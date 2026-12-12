package io.chaosforge.consortium;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 状态机与写入闸门测试（task18）。 */
class StateMachinesTest {

    @Test
    @DisplayName("接入 6 态合法迁移")
    void legalAccessTransitions() {
        assertDoesNotThrow(() -> StateMachines.requireAccessTransition(StateMachines.Access.PENDING, StateMachines.Access.CHECKED, 1));
        assertDoesNotThrow(() -> StateMachines.requireAccessTransition(StateMachines.Access.MAPPING_CONFIRMED, StateMachines.Access.IN_PRODUCTION, 2));
    }

    @Test
    @DisplayName("非法迁移被拒且带当前态/目标态/行号")
    void illegalAccessTransition() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> StateMachines.requireAccessTransition(StateMachines.Access.PENDING, StateMachines.Access.IN_PRODUCTION, 42));
        assertTrue(ex.getMessage().contains("待接入"));
        assertTrue(ex.getMessage().contains("已投产"));
        assertTrue(ex.getMessage().contains("42"));
    }

    @Test
    @DisplayName("只有已投产状态允许写入")
    void writeGateOnlyInProduction() {
        assertFalse(StateMachines.Access.PENDING.canWrite());
        assertFalse(StateMachines.Access.MAPPING_CONFIRMED.canWrite());
        assertTrue(StateMachines.Access.IN_PRODUCTION.canWrite());
    }

    @Test
    @DisplayName("未确认映射时写入闸门拒绝并给出行号")
    void gateRejectsUnconfirmed() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> StateMachines.requireWriteGate(StateMachines.Access.IN_PRODUCTION, false, 7));
        assertTrue(ex.getMessage().contains("确认"));
        assertTrue(ex.getMessage().contains("7"));
        assertDoesNotThrow(() -> StateMachines.requireWriteGate(StateMachines.Access.IN_PRODUCTION, true, 7));
        IllegalStateException ex2 = assertThrows(IllegalStateException.class,
                () -> StateMachines.requireWriteGate(StateMachines.Access.MAPPING_PENDING, true, 9));
        assertTrue(ex2.getMessage().contains("写入闸门关闭"));
        assertTrue(ex2.getMessage().contains("映射待确认"));
    }

    @Test
    @DisplayName("同步 4 态迁移")
    void syncTransitions() {
        assertDoesNotThrow(() -> StateMachines.requireSyncTransition(StateMachines.Sync.NOT_RUN, StateMachines.Sync.RUNNING));
        assertDoesNotThrow(() -> StateMachines.requireSyncTransition(StateMachines.Sync.RUNNING, StateMachines.Sync.DONE));
        assertThrows(IllegalStateException.class,
                () -> StateMachines.requireSyncTransition(StateMachines.Sync.NOT_RUN, StateMachines.Sync.DONE));
    }

    @Test
    @DisplayName("中文态名往返解析")
    void chineseRoundTrip() {
        assertEquals(StateMachines.Access.IN_PRODUCTION, StateMachines.accessFromZh("已投产"));
        assertEquals(StateMachines.Sync.PARTIAL_OR_FAILED, StateMachines.syncFromZh("部分成功/失败"));
        assertEquals("待接入", StateMachines.Access.PENDING.zh());
    }
}
