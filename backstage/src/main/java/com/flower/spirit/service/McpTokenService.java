package com.flower.spirit.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

import jakarta.annotation.PostConstruct;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.flower.spirit.dao.ConfigDao;
import com.flower.spirit.entity.ConfigEntity;

@Service
public class McpTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private ConfigDao configDao;

    @Autowired
    private ConfigService configService;

    private volatile String tokenHash;

    @PostConstruct
    void loadTokenHash() {
        List<ConfigEntity> configs = configDao.findAll();
        tokenHash = configs.isEmpty() ? null : configs.get(0).getMcpTokenHash();
    }

    public boolean isConfigured() {
        return tokenHash != null && !tokenHash.isBlank();
    }

    public boolean matches(String token) {
        String expected = tokenHash;
        if (expected == null || token == null || token.isBlank()) {
            return false;
        }
        byte[] actualHash = digest(token).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), actualHash);
    }

    public synchronized String rotate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        ConfigEntity config = configService.getData();
        config.setMcpTokenHash(digest(token));
        configDao.save(config);
        tokenHash = config.getMcpTokenHash();
        return token;
    }

    public synchronized void revoke() {
        List<ConfigEntity> configs = configDao.findAll();
        if (!configs.isEmpty()) {
            ConfigEntity config = configs.get(0);
            config.setMcpTokenHash(null);
            configDao.save(config);
        }
        tokenHash = null;
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }
}