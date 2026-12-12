package io.chaosforge.consortium.config;

import io.chaosforge.consortium.util.Json;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * state 三份 JSON 之一：机构级游标，只保留最后一条（对应源产品 STATE 只留 states[-1]）。
 *
 * <p>游标只允许前进；回退报错不静默接受。
 */
public final class StateStore {

    private final String institutionId;
    private final String cursorValue;
    private final String lastBatchRef;
    private final String accessState;   // 接入 6 态
    private final String syncState;     // 同步 4 态

    public StateStore(String institutionId, String cursorValue, String lastBatchRef,
                      String accessState, String syncState) {
        this.institutionId = institutionId;
        this.cursorValue = cursorValue;
        this.lastBatchRef = lastBatchRef;
        this.accessState = accessState;
        this.syncState = syncState;
    }

    public String institutionId() { return institutionId; }
    public String cursorValue() { return cursorValue; }
    public String lastBatchRef() { return lastBatchRef; }
    public String accessState() { return accessState; }
    public String syncState() { return syncState; }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("institution_id", institutionId);
        m.put("cursor", cursorValue);
        m.put("last_batch_ref", lastBatchRef);
        m.put("access_state", accessState);
        m.put("sync_state", syncState);
        return m;
    }

    public static StateStore fromJson(Map<String, Object> m) {
        return new StateStore(Json.str(m, "institution_id"), Json.str(m, "cursor"),
                Json.str(m, "last_batch_ref"), Json.str(m, "access_state", "待接入"),
                Json.str(m, "sync_state", "未运行"));
    }
}
