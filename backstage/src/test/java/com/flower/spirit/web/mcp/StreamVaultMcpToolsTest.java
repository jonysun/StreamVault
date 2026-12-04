package com.flower.spirit.web.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flower.spirit.common.AjaxEntity;
import com.flower.spirit.config.Global;
import com.flower.spirit.entity.CollectDataEntity;
import com.flower.spirit.service.AuthorProfileService;
import com.flower.spirit.service.CollectDataService;
import com.flower.spirit.service.CollectEnqueueResult;
import com.flower.spirit.service.CollectEnqueueService;
import com.flower.spirit.service.CollectRunState;
import com.flower.spirit.task.QuartzTaskService;

import io.modelcontextprotocol.modern.McpSchema.CallToolRequest;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.server.McpSyncResponse;


@ExtendWith(MockitoExtension.class)
class StreamVaultMcpToolsTest {

    private static final String TOOL = "submit_douyin_author";
    private static final String UID = "MS4wLjAB-example";
    private static final String PROFILE = "https://www.douyin.com/user/" + UID;
    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock private CollectDataService collectDataService;
    @Mock private AuthorProfileService authorProfileService;
    @Mock private CollectEnqueueService collectEnqueueService;
    @Mock private QuartzTaskService quartzTaskService;
    @InjectMocks private StreamVaultMcpTools tools;

    @Test
    void rejectsLocalAndNonHttpUrlsBeforeEnqueue() throws Exception {
        Method validator = StreamVaultMcpTools.class.getDeclaredMethod("isAllowedUrl", String.class);
        validator.setAccessible(true);
        StreamVaultMcpTools tools = new StreamVaultMcpTools();

        assertFalse((boolean) validator.invoke(tools, "http://127.0.0.1/video"));
        assertFalse((boolean) validator.invoke(tools, "http://192.168.1.20/video"));
        assertFalse((boolean) validator.invoke(tools, "file:///etc/passwd"));
        assertFalse((boolean) validator.invoke(tools, "http://localhost/video"));
    }

    @Test
    void registersAuthorToolAndSchedulesMonitoringByDefault() throws Exception {
        var definition = tools.find(null, TOOL).definition();
        assertThat(tools.list(null, null).tools()).contains(definition);
        assertThat(definition.inputSchema()).containsEntry("required", List.of("profileUrl"))
                .containsEntry("additionalProperties", false);
        var properties = (Map<?, ?>) definition.inputSchema().get("properties");
        assertThat(((Map<?, ?>) properties.get("monitor")).get("default")).isEqualTo(true);
        when(quartzTaskService.scheduleTask(any())).thenReturn(true);
        mockSuccessfulSave();
        when(collectEnqueueService.enqueueManual(123)).thenReturn(
                new CollectEnqueueResult(456L, 789L, CollectRunState.QUEUED, true, false));

        JsonNode response = success(Map.of("profileUrl", PROFILE + "?share=1&encoded=hello%26modal_id%3D42"));

        assertThat(response).isEqualTo(JSON.readTree("""
                {"taskId":123,"platformKey":"douyin","authorUid":"MS4wLjAB-example",
                 "taskName":"抖音作者的作品","initialFetchLimit":20,"monitor":true,
                 "monitorStatus":"SCHEDULED","status":"QUEUED","runId":"456"}
                """));
        verify(quartzTaskService).scheduleTask(argThat(task -> "Y".equals(task.getMonitoring())));
    }

    @Test
    void usesNicknameAsTaskNameAndSanitizesPathCharacters() throws Exception {
        mockSuccessfulSave();
        when(authorProfileService.resolveDouyinDisplayName(UID)).thenReturn("  作者/旅行\\<记录>  ");
        when(collectEnqueueService.enqueueManual(123)).thenReturn(
                new CollectEnqueueResult(456L, 789L, CollectRunState.QUEUED, true, false));

        JsonNode response = success(Map.of("profileUrl", PROFILE, "monitor", false));

        assertThat(response.get("taskName").asText()).isEqualTo("作者_旅行__记录_的作品");
        assertThat(response.get("monitor").asBoolean()).isFalse();
        verify(collectDataService).saveCollectData(argThat(
                task -> "作者_旅行__记录_的作品".equals(task.getTaskname())), eq(false));
        verifyNoInteractions(quartzTaskService);
    }

    @Test
    void keepsSavedSettingsAndDoesNotRequeueDuplicates() throws Exception {
        CollectDataEntity saved = new CollectDataEntity();
        saved.setId(9);
        saved.setTaskname("已有任务");
        saved.setMonitoring("Y");
        when(collectDataService.saveCollectData(any(), eq(false)))
                .thenReturn(new AjaxEntity(Global.ajax_uri_error, "任务已存在", saved));

        JsonNode response = success(Map.of("profileUrl", "https://douyin.com/user/" + UID + "?share=2",
                "taskName", "不同的名称", "initialFetchLimit", 99));

        assertThat(response).isEqualTo(JSON.readTree("""
                {"taskId":9,"platformKey":"douyin","authorUid":"MS4wLjAB-example",
                 "taskName":"已有任务","initialFetchLimit":null,"monitor":true,
                 "monitorStatus":null,"status":"ALREADY_EXISTS","runId":null}
                """));
        verifyNoInteractions(collectEnqueueService, quartzTaskService);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reportsMonitorRegistrationSeparatelyFromPausedEnqueue(boolean scheduleSucceeded) throws Exception {
        mockSuccessfulSave();
        when(collectEnqueueService.enqueueManual(123)).thenReturn(
                new CollectEnqueueResult(456L, null, CollectRunState.SKIPPED_PAUSED, true, true));
        when(quartzTaskService.scheduleTask(any())).thenReturn(scheduleSucceeded);

        JsonNode response = success(Map.of("profileUrl", PROFILE, "taskName", "  测试作者  ",
                "monitor", true, "initialFetchLimit", 100));

        assertThat(response.get("status").asText()).isEqualTo("COLLECT_PAUSED");
        assertThat(response.get("monitorStatus").asText())
                .isEqualTo(scheduleSucceeded ? "SCHEDULED" : "SCHEDULE_FAILED");
        assertThat(response.get("monitor").asBoolean()).isTrue();
        assertThat(response.get("taskName").asText()).isEqualTo("测试作者");
        assertThat(response.get("initialFetchLimit").asInt()).isEqualTo(100);
        assertThat(response.get("runId").asText()).isEqualTo("456");
        verify(quartzTaskService).scheduleTask(any());
        verifyNoInteractions(authorProfileService);
    }

    @Test
    void retainsTaskIdWhenEnqueueFailsAndTruncatesOnlyDefaultName() throws Exception {
        String longUid = "MS4" + "a".repeat(248);
        when(authorProfileService.resolveDouyinDisplayName(longUid))
                .thenThrow(new IllegalStateException("profile unavailable"));
        mockSuccessfulSave();
        when(collectEnqueueService.enqueueManual(123)).thenThrow(new IllegalStateException("queue unavailable"));

        JsonNode response = success(Map.of("profileUrl", "https://douyin.com/user/" + longUid, "monitor", false));

        assertThat(response.get("taskId").asInt()).isEqualTo(123);
        assertThat(response.get("authorUid").asText()).isEqualTo(longUid);
        assertThat(response.get("taskName").asText()).isEqualTo("抖音作者的作品");
        assertThat(response.get("status").asText()).isEqualTo("ENQUEUE_FAILED");
        assertThat(response.get("runId").isNull()).isTrue();
        verifyNoInteractions(quartzTaskService);
    }

    @Test
    void returnsCreateErrorWithoutTryingToEnqueue() throws Exception {
        when(collectDataService.saveCollectData(any(), eq(false))).thenThrow(new IllegalStateException("DB offline"));

        assertToolError(Map.of("profileUrl", PROFILE), "CREATE_FAILED");
        verifyNoInteractions(collectEnqueueService, quartzTaskService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://www.douyin.com/user/MS4-1", "https://v.douyin.com/short",
            "https://www.douyin.com/video/123", "https://www.douyin.com.evil.example/user/MS4-1",
            "https://www.douyin.com@evil.example/user/MS4-1", "https://douyin.com:123/user/MS4-1",
            "https://www.douyin.com/user/MS4-1?modal_id", "https://douyin.com/user/MS4-1?%6dodal_id=1",
            "https://www.douyin.com/user/ms4-1", "https://www.douyin.com/user/MS4-1/extra"})
    void rejectsNonProfileUrls(String url) throws Exception {
        assertToolError(Map.of("profileUrl", url), "INVALID_PROFILE_URL");
        verifyNoInteractions(collectDataService, collectEnqueueService, quartzTaskService);
    }

    @ParameterizedTest
    @MethodSource("invalidArguments")
    void rejectsInvalidArguments(String key, Object value) throws Exception {
        Map<String, Object> arguments = new HashMap<>(Map.of("profileUrl", PROFILE));
        arguments.put(key, value);
        assertToolError(arguments, "INVALID_ARGUMENT");
        verifyNoInteractions(collectDataService, collectEnqueueService, quartzTaskService, authorProfileService);
    }

    private static Stream<Arguments> invalidArguments() {
        return Stream.of(Arguments.of("extra", true), Arguments.of("profileUrl", null),
                Arguments.of("monitor", "true"), Arguments.of("monitor", null), Arguments.of("taskName", "  "),
                Arguments.of("taskName", "a".repeat(101)), Arguments.of("initialFetchLimit", 0),
                Arguments.of("initialFetchLimit", 101), Arguments.of("initialFetchLimit", 20.5),
                Arguments.of("initialFetchLimit", 4294967316L), Arguments.of("initialFetchLimit", "20"));
    }

    private void mockSuccessfulSave() {
        when(collectDataService.saveCollectData(any(), eq(false))).thenAnswer(invocation -> {
            CollectDataEntity task = invocation.getArgument(0);
            assertThat(task.getPlatform()).isEqualTo("抖音");
            assertThat(task.getOriginaladdress()).startsWith("postMS4");
            task.setId(123);
            return new AjaxEntity(Global.ajax_success, "任务创建成功", task);
        });
    }

    private CallToolResult call(Map<String, Object> arguments) {
        var request = new CallToolRequest(TOOL, arguments, null, null, null);
        var response = (McpSyncResponse.Result<?>) tools.find(null, TOOL).handler().call(null, request);
        return (CallToolResult) response.result();
    }

    private static JsonNode content(CallToolResult result) throws Exception {
        return JSON.readTree(((TextContent) result.content().get(0)).text());
    }

    private JsonNode success(Map<String, Object> arguments) throws Exception {
        CallToolResult result = call(arguments);
        assertThat(result.isError()).isNotEqualTo(true);
        return content(result);
    }

    private void assertToolError(Map<String, Object> arguments, String code) throws Exception {
        CallToolResult result = call(arguments);
        assertThat(result.isError()).isTrue();
        JsonNode response = content(result);
        assertThat(response.get("ok").asBoolean()).isFalse();
        assertThat(response.get("errorCode").asText()).isEqualTo(code);
        assertThat(response.get("error").asText()).isNotBlank();
    }
}
