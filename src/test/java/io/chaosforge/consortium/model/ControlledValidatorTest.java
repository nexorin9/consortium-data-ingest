package io.chaosforge.consortium.model;

import io.chaosforge.consortium.common.Dtos.ModelSuggestion;
import io.chaosforge.consortium.common.Dtos.Whitelist;
import io.chaosforge.consortium.model.ControlledValidator.ValidationResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 受控输出校验器单测：四类白名单违规 + 全部合法 + 部分违约整条否决。 */
class ControlledValidatorTest {

    private final ControlledValidator validator = new ControlledValidator();

    private final Whitelist whitelist = new Whitelist(
            Set.of("F01", "F02"),            // fieldCodes
            Set.of("trim", "upper"),         // conversions
            Set.of("col_a", "col_b"),        // cursorColumns
            Set.of("R01", "R02"));           // reasonCodes

    private static ModelSuggestion suggestion(Map<String, Object> data) {
        return new ModelSuggestion(true, null, data, "", 0, false, null);
    }

    private static Map<String, Object> allLegal() {
        return Map.of(
                ControlledValidator.KEY_FIELD_CODES, List.of("F01"),
                ControlledValidator.KEY_CONVERSIONS, List.of("trim"),
                ControlledValidator.KEY_CURSOR_COLUMNS, List.of("col_a"),
                ControlledValidator.KEY_REASON_CODES, List.of("R01"));
    }

    @Test
    void allLegalPasses() {
        ValidationResult r = validator.validate(suggestion(allLegal()), whitelist);
        assertTrue(r.ok(), r.rejectReason());
        assertEquals(null, r.rejectReason());
    }

    @Test
    void fieldCodeViolationRejected() {
        Map<String, Object> data = Map.of(ControlledValidator.KEY_FIELD_CODES, List.of("F99"));
        ValidationResult r = validator.validate(suggestion(data), whitelist);
        assertFalse(r.ok());
        assertTrue(r.rejectReason().contains("F99"));
        assertTrue(r.rejectReason().contains("统一字段"));
    }

    @Test
    void conversionViolationRejected() {
        Map<String, Object> data = Map.of(ControlledValidator.KEY_CONVERSIONS, List.of("drop_column"));
        ValidationResult r = validator.validate(suggestion(data), whitelist);
        assertFalse(r.ok());
        assertTrue(r.rejectReason().contains("drop_column"));
        assertTrue(r.rejectReason().contains("转换类型"));
    }

    @Test
    void cursorViolationRejected() {
        Map<String, Object> data = Map.of(ControlledValidator.KEY_CURSOR_COLUMNS, List.of("password_col"));
        ValidationResult r = validator.validate(suggestion(data), whitelist);
        assertFalse(r.ok());
        assertTrue(r.rejectReason().contains("password_col"));
        assertTrue(r.rejectReason().contains("游标候选"));
    }

    @Test
    void reasonCodeViolationRejected() {
        Map<String, Object> data = Map.of(ControlledValidator.KEY_REASON_CODES, List.of("R99"));
        ValidationResult r = validator.validate(suggestion(data), whitelist);
        assertFalse(r.ok());
        assertTrue(r.rejectReason().contains("R99"));
        assertTrue(r.rejectReason().contains("reason_code"));
    }

    @Test
    void partialViolationRejectsWholeSuggestion() {
        Map<String, Object> data = Map.of(
                ControlledValidator.KEY_FIELD_CODES, List.of("F01", "F99"),
                ControlledValidator.KEY_CONVERSIONS, List.of("trim"));
        ValidationResult r = validator.validate(suggestion(data), whitelist);
        assertFalse(r.ok(), "任一违约即整条否决，不得取部分合法字段");
        assertNotNull(r.rejectReason());
        assertTrue(r.rejectReason().contains("F99"));
    }

    @Test
    void failedSuggestionRejected() {
        ModelSuggestion failed = ModelSuggestion.error("MD-003", "HTTP 400");
        ValidationResult r = validator.validate(failed, whitelist);
        assertFalse(r.ok());
    }

    @Test
    void nullWhitelistRejected() {
        ValidationResult r = validator.validate(suggestion(allLegal()), null);
        assertFalse(r.ok());
    }
}
