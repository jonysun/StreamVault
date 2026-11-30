package com.flower.spirit.web.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.quartz.CronTrigger;
import org.quartz.Scheduler;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flower.spirit.service.CollectJobWorker;
import com.flower.spirit.service.McpTokenService;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "logging.config=classpath:logback-test.xml", "spring.quartz.auto-startup=false", "server.address=127.0.0.1"
})
class DouyinAuthorMcpSmokeTest {
    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired Scheduler scheduler;
    @Autowired McpTokenService tokens;
    @MockitoBean CollectJobWorker worker;

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient client = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String url = "jdbc:sqlite:target/douyin-mcp-smoke-" + UUID.randomUUID()
                + ".db?journal_mode=WAL&busy_timeout=10000&foreign_keys=on";
        properties.add("spring.datasource.url", () -> url);
    }

    @Test
    void endpointPersistsAndQueuesOnlyOnceAndSchedulesOnlyMonitoring() throws Exception {
        String token = tokens.rotate();
        JsonNode definitions = rpc(token, "tools/list", Map.of()).path("result").path("tools");
        assertThat(definitions.findValuesAsText("name")).contains("submit_douyin_author");
        String profile = "https://www.douyin.com/user/MS4SmokeFixture";
        JsonNode first = call(token, Map.of("profileUrl", profile));
        assertThat(first.path("status").asText()).isEqualTo("QUEUED");
        int taskId = first.path("taskId").asInt();
        assertThat(jdbc.queryForObject("SELECT omaxcur FROM biz_collect_data WHERE id = ?", Integer.class, taskId))
                .isEqualTo(20);
        assertThat(scheduler.checkExists(TriggerKey.triggerKey("trigger-" + taskId, "collect"))).isFalse();
        JsonNode duplicate = call(token, Map.of("profileUrl", profile + "?share=2", "monitor", true));
        assertThat(duplicate.path("status").asText()).isEqualTo("ALREADY_EXISTS");
        assertThat(duplicate.path("taskId").asInt()).isEqualTo(taskId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM biz_collect_run WHERE collect_task_id = ?", Integer.class,
                taskId)).isEqualTo(1);

        JsonNode monitored = call(token, Map.of("profileUrl", profile + "2", "monitor", true, "initialFetchLimit", 12));
        assertThat(monitored.path("status").asText()).isEqualTo("QUEUED");
        assertThat(monitored.path("monitorStatus").asText()).isEqualTo("SCHEDULED");
        assertThat(scheduler.getTrigger(TriggerKey.triggerKey("trigger-" + monitored.path("taskId").asInt(), "collect")))
                .isInstanceOf(CronTrigger.class);
    }

    private JsonNode call(String token, Map<String, Object> args) throws Exception {
        JsonNode result = rpc(token, "tools/call", Map.of("name", "submit_douyin_author", "arguments", args)).path("result");
        assertThat(result.path("isError").asBoolean()).withFailMessage("MCP tool result: %s", result).isFalse();
        return json.readTree(result.path("content").get(0).path("text").asText());
    }

    private JsonNode rpc(String token, String method, Map<String, Object> params) throws Exception {
        var requestParams = new HashMap<>(params);
        requestParams.put("_meta", Map.of("io.modelcontextprotocol/protocolVersion", "2026-07-28",
                "io.modelcontextprotocol/clientInfo", Map.of("name", "streamvault-test", "version", "1.0.0"),
                "io.modelcontextprotocol/clientCapabilities", Map.of()));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2026-07-28")
                .header("Mcp-Method", method);
        if (params.get("name") instanceof String name) {
            request.header("Mcp-Name", name);
        }
        var message = request
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of(
                        "jsonrpc", "2.0", "id", 1, "method", method, "params", requestParams))))
                .build();
        var response = client.send(message, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).withFailMessage("HTTP %s, body: %s", response.statusCode(), response.body())
                .isEqualTo(200);
        String body = response.body();
        if (response.headers().firstValue("Content-Type").orElse("").contains("text/event-stream")) {
            body = body.lines().filter(line -> line.startsWith("data:")).findFirst().orElseThrow().substring(5).strip();
        }
        JsonNode reply = json.readTree(body);
        assertThat(reply.has("result")).withFailMessage("MCP response: %s", reply).isTrue();
        return reply;
    }
}
