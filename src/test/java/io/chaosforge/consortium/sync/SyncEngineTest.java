package io.chaosforge.consortium.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.chaosforge.consortium.common.Dtos.SyncOutcome;
import io.chaosforge.consortium.config.CatalogConfig;
import io.chaosforge.consortium.config.StateStore;
import io.chaosforge.consortium.connect.ConnectionStore;
import io.chaosforge.consortium.mapping.UnifiedDictionary;
import io.chaosforge.consortium.util.WorkDir;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 趟次编排五条主路径与三数一致、写入闸门。 */
class SyncEngineTest {

    private static final String INST = "INST-SYNC";
    private static final String BATCH = "BATCH-1";

    @TempDir
    java.nio.file.Path temp;

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final List<String> lastBodies = new ArrayList<>();

    private record Reply(int status, String body) {}

    private String base() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    private void start(BiFunction<Integer, String, Reply> responder) throws IOException {
        calls.set(0);
        lastBodies.clear();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(IngestClient.ENDPOINT, exchange -> {
            int n = calls.incrementAndGet();
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastBodies.add(requestBody);
            Reply reply = responder.apply(n, requestBody);
            byte[] bytes = reply.body() == null ? new byte[0]
                    : reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("content-type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(reply.status(), reply.body() == null ? -1 : bytes.length);
            if (reply.body() != null) exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    /** 按实际请求体里的记录数全部接受。 */
    private static Reply ok(String body) {
        int accepted = io.chaosforge.consortium.util.Json.objects(
                io.chaosforge.consortium.util.Json.parseObject(body), "records").size();
        return new Reply(200, "{\"records_accepted\":" + accepted
                + ",\"records_rejected\":[],\"next_cursor\":\"\"}");
    }

    /** 按实际请求体里的记录数全部拒收。 */
    private static Reply rejectAll(String body) {
        int n = io.chaosforge.consortium.util.Json.objects(
                io.chaosforge.consortium.util.Json.parseObject(body), "records").size();
        StringBuilder rejected = new StringBuilder("[");
        for (int i = 0; i < n; i++) {
            if (i > 0) rejected.append(',');
            rejected.append("{\"index\":").append(i)
                    .append(",\"field\":\"dept_code\",\"reason_code\":\"TYPE_MISMATCH\",\"message\":\"全拒\"}");
        }
        rejected.append(']');
        return new Reply(200, "{\"records_accepted\":0,\"records_rejected\":"
                + rejected + ",\"next_cursor\":\"\"}");
    }

    private static List<List<String>> rows() {
        List<List<String>> out = new ArrayList<>();
        for (int d = 1; d <= 5; d++) {
            out.add(List.of(String.format("202401%02d", d), String.format("%06d", 123456 + d)));
        }
        return out;
    }

    private static UnifiedDictionary dictionary() {
        return new UnifiedDictionary("v1", "test", Map.of(), List.of(
                new UnifiedDictionary.Field("visit_date", "就诊日期", "", "date", 20, "UTF-8", false),
                new UnifiedDictionary.Field("dept_code", "科室编码", "", "string", 6, "UTF-8", false)));
    }

    private static CatalogConfig catalog(boolean confirmed) {
        return new CatalogConfig(INST, "dataset", "v1", List.of(
                new CatalogConfig.Mapping("Date", "visit_date", "主",
                        List.of("type:date", "format:yyyyMMdd"), confirmed, "tester", "now"),
                new CatalogConfig.Mapping("Dept", "dept_code", "主",
                        List.of("type:string", "code:dept8"), confirmed, "tester", "now")),
                "Date", confirmed);
    }

    private StateStore state() {
        return new StateStore(INST, "20240101", null, "已投产", "未运行");
    }

    private SyncEngine engine(WorkDir wd, BatchRegistry reg, int maxAttempts) {
        ConnectionStore cs = new ConnectionStore(wd);
        IngestClient client = new IngestClient(base(), "tok", 3000, maxAttempts);
        return new SyncEngine(cs, client, reg, SyncLock.of(wd), dictionary());
    }

    private static void assertThreeNumbers(SyncOutcome outcome) {
        var s = outcome.summary();
        assertEquals(s.readRows(), s.writtenRows() + s.rejectedRows(), s.asText());
    }

    @Test
    void 全成功游标推进到最后一行() throws IOException {
        start((n, body) -> ok(body));
        WorkDir wd = new WorkDir(temp.resolve("wd"));
        BatchRegistry reg = new BatchRegistry(wd);
        SyncOutcome outcome = engine(wd, reg, 3).run(INST, BATCH, rows(), catalog(true), state(), 2);
        assertEquals("完成", outcome.finalState());
        assertEquals("20240105", outcome.cursorAfter());
        assertEquals(3, outcome.segments().size());
        assertEquals(3, calls.get());
        assertTrue(reg.isBatchDone(INST, BATCH));
        assertEquals(0, outcome.summary().retries());
        assertThreeNumbers(outcome);
        assertTrue(outcome.summary().asText().contains("读取行数：5"));
        assertTrue(Files.isRegularFile(wd.run(INST, BATCH).resolve(BATCH + "-s1.json")));
    }

    @Test
    void 中段失败游标停在成功段末尾且失败段不重拉() throws IOException {
        start((n, body) -> n == 2 ? rejectAll(body) : ok(body));
        WorkDir wd = new WorkDir(temp.resolve("wd"));
        BatchRegistry reg = new BatchRegistry(wd);
        SyncEngine engine = engine(wd, reg, 3);
        SyncOutcome first = engine.run(INST, BATCH, rows(), catalog(true), state(), 2);
        assertEquals("部分成功/失败", first.finalState());
        assertEquals("20240102", first.cursorAfter(), "游标停在失败段起点之前");
        assertEquals(2, first.segments().size());
        assertThreeNumbers(first);

        SyncOutcome second = engine.run(INST, BATCH, rows(), catalog(true),
                new StateStore(INST, first.cursorAfter(), BATCH, "已投产", first.finalState()), 2);
        assertEquals(4, calls.get(), "已成功段不重拉：s1 跳过，s2 补写成功后继续 s3");
        assertEquals("完成", second.finalState());
        assertEquals(3, second.segments().size());
        assertThreeNumbers(second);
    }

    @Test
    void 全失败游标不推进() throws IOException {
        start((n, body) -> new Reply(400, null));
        WorkDir wd = new WorkDir(temp.resolve("wd"));
        BatchRegistry reg = new BatchRegistry(wd);
        SyncOutcome outcome = engine(wd, reg, 3).run(INST, BATCH, rows(), catalog(true), state(), 2);
        assertEquals("部分成功/失败", outcome.finalState());
        assertEquals("20240101", outcome.cursorAfter());
        assertEquals(0, outcome.accepted());
        assertFalse(reg.isBatchDone(INST, BATCH));
        assertThreeNumbers(outcome);
    }

    @Test
    void 重试后成功并计入重试次数() throws IOException {
        start((n, body) -> n <= 2 ? new Reply(500, null) : ok(body));
        WorkDir wd = new WorkDir(temp.resolve("wd"));
        BatchRegistry reg = new BatchRegistry(wd);
        SyncOutcome outcome = engine(wd, reg, 1).run(INST, BATCH, rows(), catalog(true), state(), 2);
        assertEquals("完成", outcome.finalState());
        assertEquals(2, outcome.summary().retries());
        assertEquals(5, calls.get());
        assertThreeNumbers(outcome);
    }

    @Test
    void 中断后重跑只补未完成段() throws IOException {
        start((n, body) -> ok(body));
        WorkDir wd = new WorkDir(temp.resolve("wd"));
        BatchRegistry reg = new BatchRegistry(wd);
        reg.markSegment(INST, BATCH, BATCH + "-s1",
                new io.chaosforge.consortium.common.Dtos.SegmentResult(
                        BATCH + "-s1", true, null, 2, 2, 0));
        SyncEngine engine = engine(wd, reg, 3);
        SyncOutcome outcome = engine.run(INST, BATCH, rows(), catalog(true), state(), 2);
        assertEquals(2, calls.get(), "已成功段跳过，只写两段");
        assertEquals("20240105", outcome.cursorAfter());
        assertThreeNumbers(outcome);

        int before = calls.get();
        SyncOutcome replay = engine.run(INST, BATCH, rows(), catalog(true),
                new StateStore(INST, outcome.cursorAfter(), BATCH, "已投产", outcome.finalState()), 2);
        assertEquals(before, calls.get(), "批次已成功重放零出站");
        assertTrue(replay.summary().asText().contains("该批次已成功，跳过"));
        assertThreeNumbers(replay);
    }

    @Test
    void 未确认目录不写() throws IOException {
        start((n, body) -> ok(body));
        WorkDir wd = new WorkDir(temp.resolve("wd"));
        BatchRegistry reg = new BatchRegistry(wd);
        SyncOutcome outcome = engine(wd, reg, 3).run(INST, BATCH, rows(), catalog(false), state(), 2);
        assertEquals(0, calls.get());
        assertEquals("部分成功/失败", outcome.finalState());
        assertTrue(outcome.summary().reasonDistribution().contains("SY-009"));
        assertThreeNumbers(outcome);
    }

    @Test
    void 登记写失败游标不推进() throws IOException {
        start((n, body) -> ok(body));
        WorkDir wd = new WorkDir(temp.resolve("wd"));
        java.nio.file.Path blocker = temp.resolve("bad-registry-blocker");
        Files.writeString(blocker, "not a directory");
        BatchRegistry reg = new BatchRegistry(blocker.resolve("registry"));
        SyncOutcome outcome = engine(wd, reg, 3).run(INST, BATCH, rows(), catalog(true), state(), 2);
        assertEquals("20240101", outcome.cursorAfter());
        assertEquals("部分成功/失败", outcome.finalState());
        assertTrue(outcome.summary().reasonDistribution().contains("游标不推进"));
        assertThreeNumbers(outcome);
    }
}
