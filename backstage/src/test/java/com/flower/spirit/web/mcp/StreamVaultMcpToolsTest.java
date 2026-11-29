package com.flower.spirit.web.mcp;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

class StreamVaultMcpToolsTest {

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
}