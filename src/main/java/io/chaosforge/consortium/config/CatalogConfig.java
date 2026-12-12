package io.chaosforge.consortium.config;

import io.chaosforge.consortium.util.Json;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * catalog 三份 JSON 之一：已确认的映射清单 + 编码转换链 + 确认留痕 + 字典版本。
 */
public final class CatalogConfig {

    /** 一条已确认映射。 */
    public record Mapping(String sourceColumn, String fieldCode, String primary,
                          List<String> conversions, boolean confirmed, String confirmedBy, String confirmedAt) {}

    private final String institutionId;
    private final String dataset;
    private final String catalogVersion;
    private final List<Mapping> mappings;
    private final String cursorColumn;
    private final boolean cursorConfirmed;

    public CatalogConfig(String institutionId, String dataset, String catalogVersion,
                         List<Mapping> mappings, String cursorColumn, boolean cursorConfirmed) {
        this.institutionId = institutionId;
        this.dataset = dataset;
        this.catalogVersion = catalogVersion;
        this.mappings = new ArrayList<>(mappings);
        this.cursorColumn = cursorColumn;
        this.cursorConfirmed = cursorConfirmed;
    }

    public String institutionId() { return institutionId; }
    public String dataset() { return dataset; }
    public String catalogVersion() { return catalogVersion; }
    public List<Mapping> mappings() { return List.copyOf(mappings); }
    public String cursorColumn() { return cursorColumn; }
    public boolean cursorConfirmed() { return cursorConfirmed; }

    /** 写入闸门：所有映射确认 + 游标确认 + 已投产（投产态由外部状态机判断）。 */
    public boolean allConfirmed() {
        if (!cursorConfirmed) return false;
        if (mappings.isEmpty()) return false;
        return mappings.stream().allMatch(Mapping::confirmed);
    }

    /** 歧义源列不得进入 catalog（MappingAdvisor 写盘前拦截后调用）。 */
    public boolean hasUnconfirmed() {
        return !allConfirmed();
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("institution_id", institutionId);
        m.put("dataset", dataset);
        m.put("catalog_version", catalogVersion);
        m.put("cursor_column", cursorColumn);
        m.put("cursor_confirmed", cursorConfirmed);
        List<Object> ms = new ArrayList<>();
        for (Mapping x : mappings) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("source_column", x.sourceColumn());
            one.put("field_code", x.fieldCode());
            one.put("primary", x.primary());
            one.put("conversions", x.conversions());
            one.put("confirmed", x.confirmed());
            one.put("confirmed_by", x.confirmedBy());
            one.put("confirmed_at", x.confirmedAt());
            ms.add(one);
        }
        m.put("mappings", ms);
        return m;
    }

    public static CatalogConfig fromJson(Map<String, Object> m) {
        List<Mapping> mappings = new ArrayList<>();
        for (Map<String, Object> one : Json.objects(m, "mappings")) {
            mappings.add(new Mapping(
                    Json.str(one, "source_column"), Json.str(one, "field_code"),
                    Json.str(one, "primary", "主"), Json.strings(one, "conversions"),
                    Json.bool(one, "confirmed", false),
                    Json.str(one, "confirmed_by"), Json.str(one, "confirmed_at")));
        }
        return new CatalogConfig(Json.str(m, "institution_id"), Json.str(m, "dataset"),
                Json.str(m, "catalog_version"), mappings, Json.str(m, "cursor_column"),
                Json.bool(m, "cursor_confirmed", false));
    }
}
