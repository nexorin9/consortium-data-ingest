package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** 三态状态机测试：加载 / 空 / 错误 / 内容切换与重试回调。 */
class ViewStateTest {

    @Test
    void initialStateIsEmpty() {
        ViewState v = new ViewState();
        assertEquals(ViewState.State.EMPTY, v.state());
        assertEquals("", v.errorCode());
    }

    @Test
    void loadingThenEmpty() {
        ViewState v = new ViewState();
        v.setState(ViewState.State.LOADING, "正在加载机构列表", "", null);
        assertEquals(ViewState.State.LOADING, v.state());
        assertEquals("正在加载机构列表", v.text());
        v.setState(ViewState.State.EMPTY, "尚未接入机构，点此开始接入", "", null);
        assertEquals(ViewState.State.EMPTY, v.state());
    }

    @Test
    void errorStateCarriesCodeAndRetry() {
        ViewState v = new ViewState();
        AtomicInteger retries = new AtomicInteger();
        v.setState(ViewState.State.ERROR, "连接失败", "SY-010", retries::incrementAndGet);
        assertEquals(ViewState.State.ERROR, v.state());
        assertEquals("SY-010", v.errorCode());
        assertEquals("连接失败", v.text());
        v.fireRetry();
        assertEquals(1, retries.get());
    }

    @Test
    void contentStateHasNoErrorCodeAndNoRetry() {
        ViewState v = new ViewState();
        v.setState(ViewState.State.CONTENT, "", "", null);
        assertEquals(ViewState.State.CONTENT, v.state());
        assertEquals("", v.errorCode());
        v.fireRetry();
        assertEquals(ViewState.State.CONTENT, v.state());
    }
}
