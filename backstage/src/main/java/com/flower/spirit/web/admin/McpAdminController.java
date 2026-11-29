package com.flower.spirit.web.admin;

import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.flower.spirit.common.AjaxEntity;
import com.flower.spirit.config.Global;
import com.flower.spirit.service.McpTokenService;

@RestController
@RequestMapping("/admin/api/mcp/token")
public class McpAdminController {

    @Autowired
    private McpTokenService mcpTokenService;

    @GetMapping
    public AjaxEntity status() {
        return new AjaxEntity(Global.ajax_success, "MCP token status loaded",
                Map.of("configured", mcpTokenService.isConfigured()));
    }

    @PostMapping("/rotate")
    public AjaxEntity rotate() {
        String token = mcpTokenService.rotate();
        return new AjaxEntity(Global.ajax_success, "MCP token rotated. Copy it now; it will not be shown again.",
                Map.of("token", token));
    }

    @PostMapping("/revoke")
    public AjaxEntity revoke() {
        mcpTokenService.revoke();
        return new AjaxEntity(Global.ajax_success, "MCP token revoked", null);
    }
}