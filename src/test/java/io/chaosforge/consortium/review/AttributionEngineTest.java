package io.chaosforge.consortium.review;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos.AttributionSource;
import io.chaosforge.consortium.common.Dtos.FailureRow;
import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.common.Dtos.RejectedRecord;
import io.chaosforge.consortium.model.ModelGateway;
import io.chaosforge.consortium.util.Json;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 归因引擎五条核心行为测试（假 ModelGateway，无网络）。
 *
 * <p>归因能力在源产品中无对应模块，属本项目新建能力。
 */
class AttributionEngineTest {

    /** 假网关：可配置返回建议、可用性与调用次数。 */
    private static final class FakeGateway implements ModelGateway {
        private final ModelSuggestion answer;
        private final boolean available;
        private int calls;
        private ModelRequest lastRequest;

        FakeGateway(ModelSuggestion answer, boolean available) {
            this.answer = answer;
            this.available = available;
        }

        @Override
        public ModelSuggestion suggest(ModelRequest request) {
            calls++;
            lastRequest = request;
            if (!available) throw new AssertionError("不可达网关不应被调用");
            return answer;
        }

        @Override
        public boolean available() { return available; }
    }

    private static ModelSuggestion ok(String reasonCode) {
        return new ModelSuggestion(true, "", Map.of("reason_code", reasonCode), "", 1L, false, null);
    }

    private static RejectedRecord unknownRecord() {
        return new RejectedRecord(9, "备注", "UNKNOWN_REASON", "网关拒收，原因未分类");
    }

    @Test
    void ruleHitDoesNotCallModel() {
        FakeGateway gw = new FakeGateway(ok("DICTIONARY_MISMATCH"), true);
        FailureRow row = new AttributionEngine(gw)
                .attribute(new RejectedRecord(1, "诊断编码", "SY-002", "长度超限"), "A0001");
        assertEquals(AttributionSource.RULE, row.source());
        assertEquals(RejectReason.LENGTH_EXCEEDED.name(), row.reasonCategory());
        assertEquals(0, gw.calls);
        assertFalse(row.suggestion().contains(AttributionEngine.RULE_ONLY_NOTICE));
    }

    @Test
    void ruleMissGoesToModelWithRestrictedInput() {
        FakeGateway gw = new FakeGateway(ok("DICTIONARY_MISMATCH"), true);
        Map<String, Object> dictionary = Map.of("field_code", "诊断编码", "version", "v3");
        FailureRow row = new AttributionEngine(gw)
                .attribute(unknownRecord(), "abc123", dictionary, Set.of("DICTIONARY_MISMATCH"));

        assertEquals(AttributionSource.MODEL, row.source());
        assertEquals(RejectReason.DICTIONARY_MISMATCH.name(), row.reasonCategory());
        assertEquals(1, gw.calls);
        assertNotNull(gw.lastRequest);
        assertEquals("拒收归因", gw.lastRequest.purpose());
        Map<String, Object> ctx = gw.lastRequest.context();
        assertEquals("UNKNOWN_REASON", ctx.get("reason_code"));
        assertEquals("备注", ctx.get("field"));
        assertEquals("长度=6,混合", ctx.get("value_shape"));
        assertEquals(dictionary, ctx.get("dictionary"));
        assertTrue(gw.lastRequest.whitelist().reasonCodes().contains("DICTIONARY_MISMATCH"));
        assertFalse(Json.stringify(ctx).contains("abc123"), "模型请求不得含原值");
    }

    @Test
    void rejectedModelSuggestionFallsBackToRuleOther() {
        FakeGateway gw = new FakeGateway(ok("NOT_A_REASON"), true);
        FailureRow row = new AttributionEngine(gw).attribute(unknownRecord(), "abc123");
        assertEquals(AttributionSource.RULE, row.source());
        assertEquals(RejectReason.OTHER.name(), row.reasonCategory());
        assertEquals("网关拒收，原因未分类", row.rawMessage());

        FakeGateway degraded = new FakeGateway(ModelSuggestion.degraded("模型不可用"), true);
        FailureRow row2 = new AttributionEngine(degraded).attribute(unknownRecord(), "abc123");
        assertEquals(RejectReason.OTHER.name(), row2.reasonCategory());
    }

    @Test
    void unavailableGatewayUsesRulesOnlyWithNotice() {
        FakeGateway gw = new FakeGateway(null, false);
        AttributionEngine engine = new AttributionEngine(gw);
        assertFalse(engine.modelEnabled());

        FailureRow other = engine.attribute(unknownRecord(), "abc123");
        assertEquals(AttributionSource.RULE, other.source());
        assertEquals(RejectReason.OTHER.name(), other.reasonCategory());
        assertTrue(other.suggestion().contains(AttributionEngine.RULE_ONLY_NOTICE));
        assertEquals(0, gw.calls);

        FailureRow hit = engine.attribute(new RejectedRecord(2, "编码", "SY-004", "编码位数不符"), "12345");
        assertEquals(RejectReason.CODE_DIGITS.name(), hit.reasonCategory());
        assertTrue(hit.suggestion().contains(AttributionEngine.RULE_ONLY_NOTICE));
    }

    @Test
    void attributionOnlyProducesPendingDraft(@TempDir Path temp) {
        FakeGateway gw = new FakeGateway(ok("DICTIONARY_MISMATCH"), true);
        FailureRow row = new AttributionEngine(gw).attribute(unknownRecord(), "abc123");
        assertEquals(FailureList.PENDING, row.disposition());
        assertFalse(java.nio.file.Files.exists(temp.resolve("audit").resolve("audit.jsonl")),
                "归因本身不得写处置审计");
    }
}
