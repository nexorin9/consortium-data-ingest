package io.chaosforge.consortium.connect;

import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.config.ConnectionConfig;
import io.chaosforge.consortium.config.StateStore;
import io.chaosforge.consortium.util.Errors;
import io.chaosforge.consortium.util.Json;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 连接三份 JSON 的读写与校验：一条连接由 config/catalog/state 三份定义，缺一即不成立。
 */
public final class ConnectionStore {

    private final WorkDir workDir;

    public ConnectionStore(WorkDir workDir) { this.workDir = workDir; }

    public WorkDir workDir() { return workDir; }

    /** 写入三份 JSON。 */
    public void save(ConnectionConfig config, CatalogConfig catalog, StateStore state) throws IOException {
        Files.createDirectories(workDir.connections());
        Json.write(workDir.config(config.institutionId()), config.toJson());
        Json.write(workDir.catalog(catalog.institutionId()), catalog.toJson());
        Json.write(workDir.state(state.institutionId()), state.toJson());
    }

    /** 三份齐全才成立；缺任一份显式报错（AU-002）。 */
    public boolean exists(String institutionId) {
        return Files.isRegularFile(workDir.config(institutionId))
                && Files.isRegularFile(workDir.catalog(institutionId))
                && Files.isRegularFile(workDir.state(institutionId));
    }

    /** 校验并列出缺失的文件名（不含路径前缀）。 */
    public List<String> missingParts(String institutionId) {
        List<String> miss = new ArrayList<>();
        if (!Files.isRegularFile(workDir.config(institutionId))) miss.add("config");
        if (!Files.isRegularFile(workDir.catalog(institutionId))) miss.add("catalog");
        if (!Files.isRegularFile(workDir.state(institutionId))) miss.add("state");
        return miss;
    }

    /** 缺一即抛显式错误。 */
    public void requireComplete(String institutionId) {
        List<String> miss = missingParts(institutionId);
        if (!miss.isEmpty()) {
            throw new IllegalStateException(Errors.message("AU-002")
                    + "：" + institutionId + " 缺少 " + String.join("/", miss));
        }
    }

    public ConnectionConfig loadConfig(String institutionId) throws IOException {
        requireComplete(institutionId);
        return ConnectionConfig.fromJson(Json.readObject(workDir.config(institutionId)));
    }

    public CatalogConfig loadCatalog(String institutionId) throws IOException {
        requireComplete(institutionId);
        return CatalogConfig.fromJson(Json.readObject(workDir.catalog(institutionId)));
    }

    public StateStore loadState(String institutionId) throws IOException {
        requireComplete(institutionId);
        return StateStore.fromJson(Json.readObject(workDir.state(institutionId)));
    }

    public void saveCatalog(String institutionId, CatalogConfig catalog) throws IOException {
        Json.write(workDir.catalog(institutionId), catalog.toJson());
    }

    public void saveState(String institutionId, StateStore state) throws IOException {
        Json.write(workDir.state(institutionId), state.toJson());
    }

    /** 列出所有已建立的机构 id（按 config 文件）。 */
    public List<String> listInstitutions() throws IOException {
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(workDir.connections())) return out;
        try (var stream = Files.list(workDir.connections())) {
            stream.filter(p -> p.getFileName().toString().endsWith(".config.json"))
                    .forEach(p -> {
                        String name = p.getFileName().toString();
                        out.add(name.substring(0, name.length() - ".config.json".length()));
                    });
        }
        out.sort(String::compareTo);
        return out;
    }
}
