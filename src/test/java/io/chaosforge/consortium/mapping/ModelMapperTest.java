package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.MappingCandidate;
import io.chaosforge.consortium.common.Dtos.ModelRequest;
import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.common.Dtos.SampleTable;
import io.chaosforge.consortium.model.ControlledValidator;
import io.chaosforge.consortium.model.ModelGateway;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 模型语义映射单元测试（假网关实现接口，不依赖厂商实现）。 */
class ModelMapperTest {

    /** 测试内假网关：按调用次序返回预设建议，并记录每次请求。 */
    static final class FakeGateway implements ModelGateway {
        final List<ModelSuggestion> suggestions = new ArrayList<>();
        final List<ModelRequest> requests = new ArrayList<>();
        boolean available = true;

        @Override
        public ModelSuggestion suggest(ModelRequest request) {
            requests.add(request);
            int index = requests.size() - 1;
            if (index >= suggestions.size()) return ModelSuggestion.error("MD-001", "无预设建议");
            return suggestions.get(index);
        }

        @Override
        public boolean available() { return available; }
    }

    private static ModelSuggestion ok(String code, String column) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(ControlledValidator.KEY_FIELD_CODES, List.of(code));
        data.put("sourceColumns", List.of(column));
        return new ModelSuggestion(true, null, data, "{}", 5, false, null);
    }

    private static UnifiedDictionary dict() {
        return new UnifiedDictionary("2024.1", "unit-test", Map.of(), List.of(
                field("F1", "患者编号", "VARCHAR", 50),
                field("F2", "科室编码", "VARCHAR", 20)));
    }

    private static UnifiedDictionary.Field field(String code, String name, String type, int len) {
        return new UnifiedDictionary.Field(code, name, "A", type, len, "UTF-8", false);
    }

    private static SampleTable idSample() {
        return new SampleTable(List.of("患者编号"),
                List.of(List.of("110101199001011234")), "UTF-8", "高");
    }

    @Test
    void sameColumnDifferentInstitutionGetsDifferentSuggestion() {
        FakeGateway gateway = new FakeGateway();
        gateway.suggestions.add(ok("F1", "患者编号"));
        gateway.suggestions.add(ok("F2", "患者编号"));
        ModelMapper mapper = new ModelMapper(gateway, dict());
        SampleTable sample = idSample();

        List<MappingCandidate> a = mapper.map(sample, "INST_A");
        List<MappingCandidate> b = mapper.map(sample, "INST_B");

        assertEquals("F1", a.get(0).fieldCode());
        assertEquals("F2", b.get(0).fieldCode());
        assertTrue(gateway.requests.get(0).prompt().contains("INST_A"));
        assertTrue(gateway.requests.get(1).prompt().contains("INST_B"));
        assertTrue(gateway.requests.get(0).prompt().contains("18位身份证形态"));
    }

    @Test
    void requestIsRestrictedAndMasked() {
        FakeGateway gateway = new FakeGateway();
        gateway.suggestions.add(ok("F1", "患者编号"));
        new ModelMapper(gateway, dict()).map(idSample(), "INST_A");

        ModelRequest request = gateway.requests.get(0);
        assertEquals("mapping", request.purpose());
        assertTrue(request.prompt().contains("字典版本=2024.1"));
        assertTrue(request.prompt().contains("患者编号"));
        assertTrue(request.prompt().contains("长度=18,全数字"));
        assertTrue(request.whitelist().fieldCodes().contains("F1"));
        assertTrue(request.whitelist().cursorColumns().contains("患者编号"));
        assertFalse(request.prompt().contains("110101199001011234"), "prompt 不得含原值");
    }

    @Test
    void valueShapeRulesAreInPrompt() {
        FakeGateway gateway = new FakeGateway();
        gateway.suggestions.add(ok("F2", "科室编码"));
        SampleTable sample = new SampleTable(List.of("药品码", "科室码", "就诊日期"), List.of(
                List.of("X1234567890123456789012", "123456", "20260101")), "UTF-8", "高");

        new ModelMapper(gateway, dict()).map(sample, "INST_A");

        String prompt = gateway.requests.get(0).prompt();
        assertTrue(prompt.contains("codeKind=DRUG23"), "23 位医保药品码");
        assertTrue(prompt.contains("codeKind=ICD9CM3"), "6 位纯数字编码");
        assertTrue(prompt.contains("dateShape=YYYYMMDD"), "yyyyMMdd 日期");
        assertTrue(prompt.contains("23位医保药品码"));
        assertTrue(prompt.contains("18位身份证形态"));
    }

    @Test
    void schemaRejectedSuggestionDoesNotEnterResult() {
        FakeGateway gateway = new FakeGateway();
        gateway.suggestions.add(ok("不在白名单", "患者编号"));
        gateway.suggestions.add(ok("不在白名单", "患者编号"));

        List<MappingCandidate> result = new ModelMapper(gateway, dict()).map(idSample(), "INST_A");

        assertTrue(result.isEmpty(), "校验两次失败，否决建议不得进候选");
        assertEquals(2, gateway.requests.size(), "失败重试恰好 1 次");
        assertTrue(gateway.requests.get(1).prompt().contains("否决原因"));
        assertTrue(gateway.requests.get(1).prompt().contains("不在白名单"));
    }

    @Test
    void singleRetryCanSucceed() {
        FakeGateway gateway = new FakeGateway();
        gateway.suggestions.add(ok("不在白名单", "患者编号"));
        gateway.suggestions.add(ok("F1", "患者编号"));

        List<MappingCandidate> result = new ModelMapper(gateway, dict()).map(idSample(), "INST_A");

        assertEquals(1, result.size());
        assertEquals("F1", result.get(0).fieldCode());
        assertTrue(result.get(0).accepted());
        assertEquals(2, gateway.requests.size());
    }

    @Test
    void unavailableGatewayFallsBackToMechanicalAndMarksAllUnconfirmed() {
        FakeGateway gateway = new FakeGateway();
        gateway.available = false;

        List<MappingCandidate> result = new ModelMapper(gateway, dict()).map(idSample(), "INST_A");

        assertFalse(result.isEmpty(), "降级应回落机械基线");
        assertTrue(result.stream().noneMatch(MappingCandidate::accepted), "降级候选全部未确认");
        assertEquals("F1", result.get(0).fieldCode());
        assertTrue(result.get(0).basis().contains("MD-006"));
        assertTrue(gateway.requests.isEmpty(), "不可用时不应调用 suggest");
    }

    @Test
    void acceptedCandidateBasisReferencesShapeDefinitionAndVersion() {
        FakeGateway gateway = new FakeGateway();
        gateway.suggestions.add(ok("F1", "患者编号"));

        List<MappingCandidate> result = new ModelMapper(gateway, dict()).map(idSample(), "INST_A");

        assertEquals(1, result.size());
        MappingCandidate c = result.get(0);
        assertTrue(c.basis().contains("样例值形态=长度=18,全数字"));
        assertTrue(c.basis().contains("字典字段定义=field_code=F1"));
        assertTrue(c.basis().contains("字典版本=2024.1"));
        assertTrue(c.basis().contains("18位身份证形态"));
    }
}
