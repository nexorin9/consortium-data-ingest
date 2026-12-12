package io.chaosforge.consortium.config;

import io.chaosforge.consortium.util.Json;
import java.util.LinkedHashMap;
import java.util.Map;

/** 连接配置值对象（config 三份 JSON 之一）：源类型、表、游标、凭据位句柄。 */
public final class ConnectionConfig {

    private final String institutionId;
    private final String dataset;
    private final String sourceType;      // JDBC / REST / FILE
    private final String sourceTable;
    private final String cursorColumn;
    private final String credentialRef;   // 只存环境变量位名句柄，不存口令
    private final int pageSize;

    public ConnectionConfig(String institutionId, String dataset, String sourceType,
                            String sourceTable, String cursorColumn, String credentialRef, int pageSize) {
        this.institutionId = institutionId;
        this.dataset = dataset;
        this.sourceType = sourceType;
        this.sourceTable = sourceTable;
        this.cursorColumn = cursorColumn;
        this.credentialRef = credentialRef;
        this.pageSize = pageSize;
    }

    public String institutionId() { return institutionId; }
    public String dataset() { return dataset; }
    public String sourceType() { return sourceType; }
    public String sourceTable() { return sourceTable; }
    public String cursorColumn() { return cursorColumn; }
    public String credentialRef() { return credentialRef; }
    public int pageSize() { return pageSize; }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("institution_id", institutionId);
        m.put("dataset", dataset);
        m.put("source_type", sourceType);
        m.put("source_table", sourceTable);
        m.put("cursor_column", cursorColumn);
        m.put("credential_ref", credentialRef);
        m.put("page_size", pageSize);
        return m;
    }

    public static ConnectionConfig fromJson(Map<String, Object> m) {
        return new ConnectionConfig(
                Json.str(m, "institution_id"), Json.str(m, "dataset"), Json.str(m, "source_type"),
                Json.str(m, "source_table"), Json.str(m, "cursor_column"), Json.str(m, "credential_ref"),
                Json.intOr(m, "page_size", 500));
    }
}
