package io.chaosforge.consortium.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.chaosforge.consortium.common.Dtos;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 四页向导测试：逐页产出文本、能力矩阵开关、JDBC / REST 差异。 */
class OnboardingWizardTest {

    @Test
    void fourPagesEachHaveIndependentOutput() {
        OnboardingWizard.Model m = OnboardingWizard.model(Dtos.SourceCapabilities.jdbc(),
                12, 48, 21, true);
        List<String> outputs = m.allOutputs();
        assertEquals(4, outputs.size());
        assertTrue(outputs.get(0).contains("check"));
        assertTrue(outputs.get(0).contains("产出：连接配置（config）"));
        assertTrue(outputs.get(1).contains("discover"));
        assertTrue(outputs.get(1).contains("产出：目录清单（catalog）"));
        assertTrue(outputs.get(2).contains("21 条映射"));
        assertTrue(outputs.get(2).contains("产出：映射清单（catalog）"));
        assertTrue(outputs.get(3).contains("config / catalog / state 三份 JSON"));
        assertTrue(outputs.get(3).contains("投产完成"));
        assertEquals("试连", OnboardingWizard.pageTitle(1));
        assertEquals("投产", OnboardingWizard.pageTitle(4));
    }

    @Test
    void jdbcSkipsExportSchema() {
        String out = OnboardingWizard.output(Dtos.SourceCapabilities.jdbc(),
                OnboardingWizard.PAGE_DISCOVER, 12, 48, 21, true);
        assertTrue(out.contains("列枚举"), out);
        assertTrue(out.contains("export-schema"), out);
        assertTrue(out.contains("跳过"), out);
    }

    @Test
    void restDegradesDiscoverToSampleUpload() {
        String out = OnboardingWizard.output(Dtos.SourceCapabilities.rest(),
                OnboardingWizard.PAGE_DISCOVER, 3, 30, 12, true);
        assertTrue(out.contains("降级"), out);
        assertTrue(out.contains("样例上传"), out);
        assertTrue(out.contains("listTables=false"), out);
        assertTrue(out.contains("产出：样例清单（catalog）"), out);
        assertFalse(out.contains("export-schema"), out);
    }

    @Test
    void capabilitiesMatrixGatesPages() {
        Dtos.SourceCapabilities jdbc = Dtos.SourceCapabilities.jdbc();
        for (int p = 1; p <= 4; p++) assertTrue(OnboardingWizard.capabilitiesMatch(jdbc, p));
        Dtos.SourceCapabilities rest = Dtos.SourceCapabilities.rest();
        assertTrue(OnboardingWizard.capabilitiesMatch(rest, 1));
        assertTrue(OnboardingWizard.capabilitiesMatch(rest, 2));
        assertTrue(OnboardingWizard.capabilitiesMatch(rest, 3));
        assertTrue(OnboardingWizard.capabilitiesMatch(rest, 4));
        Dtos.SourceCapabilities none = new Dtos.SourceCapabilities(false, false, false, false);
        assertFalse(OnboardingWizard.capabilitiesMatch(none, 1));
        assertFalse(OnboardingWizard.capabilitiesMatch(none, 2));
        assertFalse(OnboardingWizard.capabilitiesMatch(none, 3));
        assertFalse(OnboardingWizard.capabilitiesMatch(none, 4));
        assertFalse(OnboardingWizard.capabilitiesMatch(null, 1));
        assertFalse(OnboardingWizard.capabilitiesMatch(jdbc, 99));
    }

    @Test
    void modelProducesSameOutputAsStaticAndReflectsCommitFlag() {
        OnboardingWizard.Model m = OnboardingWizard.model(Dtos.SourceCapabilities.rest(),
                3, 30, 12, false);
        assertEquals(OnboardingWizard.output(Dtos.SourceCapabilities.rest(), 2, 3, 30, 12, false),
                m.pageOutput(2));
        assertTrue(m.pageOutput(4).contains("投产待执行"));
        assertTrue(m.pageAvailable(2));
        assertFalse(OnboardingWizard.output(null, 99, 0, 0, 0, false).isEmpty());
    }
}
