package io.chaosforge.consortium.mapping;

import io.chaosforge.consortium.common.Dtos.Ambiguity;
import io.chaosforge.consortium.common.Dtos.MappingCandidate;
import io.chaosforge.consortium.config.CatalogConfig;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 映射歧义检测与拒绝单元测试。 */
class MappingAdvisorTest {

    private static MappingCandidate c(String col, String code, String conf, String basis, boolean accepted) {
        return new MappingCandidate(col, code, conf, basis, accepted);
    }

    private static UnifiedDictionary dict() {
        return new UnifiedDictionary("2024.1", "unit-test", Map.of(),
                List.of(new UnifiedDictionary.Field("F1", "字段一", "A", "VARCHAR", 20, "UTF-8", false),
                        new UnifiedDictionary.Field("F2", "字段二", "A", "VARCHAR", 20, "UTF-8", false)));
    }

    private static boolean has(List<Ambiguity> list, String type) {
        return list.stream().anyMatch(a -> a.conflictType().equals(type));
    }

    @Test
    void oneToManyIsDetected() {
        List<MappingCandidate> merged = List.of(
                c("源列A", "F1", "高", "依据一", false),
                c("源列A", "F2", "中", "依据二", false));

        List<Ambiguity> found = MappingAdvisor.detect(merged, Map.of());

        assertTrue(has(found, MappingAdvisor.ONE_TO_MANY));
        assertEquals("源列A", found.stream().filter(a -> a.conflictType().equals(MappingAdvisor.ONE_TO_MANY))
                .findFirst().orElseThrow().sourceColumn());
    }

    @Test
    void manyToOneIsDetectedWhenNoPrimaryMark() {
        List<MappingCandidate> merged = List.of(
                c("列A", "F1", "高", "依据一", false),
                c("列B", "F1", "中", "依据二", false));

        List<Ambiguity> found = MappingAdvisor.detect(merged, Map.of());

        assertTrue(has(found, MappingAdvisor.MANY_TO_ONE));
    }

    @Test
    void sameColumnDifferentMeaningAcrossInstitutionsIsDetected() {
        Map<String, List<MappingCandidate>> cross = Map.of(
                "INST_A", List.of(c("患者编号", "F1", "高", "A 机构依据", false)),
                "INST_B", List.of(c("患者编号", "F2", "高", "B 机构依据", false)));

        List<Ambiguity> found = MappingAdvisor.detect(List.of(), cross);

        assertTrue(has(found, MappingAdvisor.CROSS_INSTITUTION));
        Ambiguity a = found.stream().filter(x -> x.conflictType().equals(MappingAdvisor.CROSS_INSTITUTION))
                .findFirst().orElseThrow();
        assertEquals("患者编号", a.sourceColumn());
        String bothInstitutions = a.basisA() + a.basisB();
        assertTrue(bothInstitutions.contains("INST_A") && bothInstitutions.contains("INST_B"),
                "依据须同时覆盖两个机构（机构迭代顺序不固定）");
    }

    @Test
    void confidenceTieIsDetected() {
        List<MappingCandidate> merged = List.of(
                c("源列A", "F1", "高", "依据一", false),
                c("源列A", "F2", "高", "依据二", false));

        List<Ambiguity> found = MappingAdvisor.detect(merged, Map.of());

        assertTrue(has(found, MappingAdvisor.CONFIDENCE_TIE));
        assertTrue(has(found, MappingAdvisor.ONE_TO_MANY));
        assertEquals(2, found.stream().filter(a -> a.conflictType().equals(MappingAdvisor.CONFIDENCE_TIE))
                .findFirst().orElseThrow().candidateFieldCodes().size());
    }

    @Test
    void primarySecondaryMarkRemovesManyToOneAndFlowsToCatalog() {
        List<MappingCandidate> merged = List.of(
                c("列A", "F1", "高", "依据一 " + MappingAdvisor.PRIMARY_MARK, true),
                c("列B", "F1", "中", "依据二 " + MappingAdvisor.SECONDARY_MARK, true));

        List<Ambiguity> found = MappingAdvisor.detect(merged, Map.of());
        assertFalse(has(found, MappingAdvisor.MANY_TO_ONE));

        List<MappingCandidate> accepted = MappingAdvisor.filterAccepted(merged, found);
        assertEquals(2, accepted.size());
        CatalogConfig catalog = MappingAdvisor.buildCatalog("I1", "D1", dict(), accepted, "列A", true, "张三", "2026-01-01T00:00:00");
        assertEquals("主", catalog.mappings().get(0).primary());
        assertEquals("次", catalog.mappings().get(1).primary());
        assertTrue(catalog.allConfirmed());
    }

    @Test
    void ambiguousColumnsNeverEnterCatalog() {
        List<MappingCandidate> merged = List.of(
                c("源列A", "F1", "高", "依据一", true),
                c("源列A", "F2", "高", "依据二", true),
                c("干净列", "F1", "高", "依据三", true));

        List<Ambiguity> found = MappingAdvisor.detect(merged, Map.of());
        List<MappingCandidate> accepted = MappingAdvisor.filterAccepted(merged, found);

        assertEquals(1, accepted.size());
        assertEquals("干净列", accepted.get(0).sourceColumn());
        CatalogConfig catalog = MappingAdvisor.buildCatalog("I1", "D1", dict(), accepted, "干净列", true, "张三", "2026-01-01T00:00:00");
        assertEquals(1, catalog.mappings().size());
        assertEquals("干净列", catalog.mappings().get(0).sourceColumn());
        assertEquals("2024.1", catalog.catalogVersion());
    }

    @Test
    void buildCatalogRejectsResidualAmbiguity() {
        List<MappingCandidate> residual = List.of(
                c("源列A", "F1", "高", "依据一", true),
                c("源列A", "F2", "高", "依据二", true));
        assertThrows(IllegalStateException.class,
                () -> MappingAdvisor.buildCatalog("I1", "D1", dict(), residual, "源列A", true, "张三", "2026-01-01T00:00:00"));
    }
}
