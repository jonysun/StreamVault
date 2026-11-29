package com.flower.spirit.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.flower.spirit.dao.ConfigDao;
import com.flower.spirit.entity.ConfigEntity;

class McpTokenServiceTest {

    private ConfigDao configDao;
    private ConfigService configService;
    private McpTokenService tokenService;
    private ConfigEntity config;

    @BeforeEach
    void setUp() {
        configDao = mock(ConfigDao.class);
        configService = mock(ConfigService.class);
        config = new ConfigEntity();
        tokenService = new McpTokenService();
        ReflectionTestUtils.setField(tokenService, "configDao", configDao);
        ReflectionTestUtils.setField(tokenService, "configService", configService);
        when(configService.getData()).thenReturn(config);
    }

    @Test
    void generatedTokenIsOneTimeAndStoredOnlyAsHash() {
        String token = tokenService.rotate();
        assertTrue(tokenService.matches(token));
        assertFalse(tokenService.matches("wrong-token"));
        assertFalse(config.getMcpTokenHash().equals(token));
        assertTrue(config.getMcpTokenHash().matches("[0-9a-f]{64}"));
        verify(configDao).save(config);
    }

    @Test
    void revokedTokenStopsAuthenticating() {
        String token = tokenService.rotate();
        when(configDao.findAll()).thenReturn(List.of(config));
        tokenService.revoke();
        assertFalse(tokenService.matches(token));
        assertFalse(tokenService.isConfigured());
    }
}