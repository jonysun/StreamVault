package com.flower.spirit.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import jakarta.servlet.http.HttpServlet;

import com.flower.spirit.service.McpTokenService;
import com.flower.spirit.web.mcp.McpBearerTokenFilter;
import com.flower.spirit.web.mcp.StreamVaultMcpTools;

@Configuration
public class McpServerConfiguration {

    @Bean
    McpServer streamVaultMcpServer(StreamVaultMcpTools tools) {
        return McpServer.builder()
                .serverInfo(Implementation.builder("streamvault", "0.0.1").build())
                .feature(io.modelcontextprotocol.modern.server.feature.ToolsFeature.ofSync(tools))
                .build();
    }

    @Bean
    HttpServletMcpTransport streamVaultMcpTransport(McpServer server) {
        return HttpServletMcpTransport.builder(server)
                .endpoint("/mcp")
                .maxRequestSize(64 * 1024)
                .httpHeaderValidator(DefaultServerTransportSecurityValidator.builder().build())
                .build();
    }

    @Bean
    ServletRegistrationBean<HttpServlet> streamVaultMcpServlet(HttpServletMcpTransport transport) {
        ServletRegistrationBean<HttpServlet> registration = new ServletRegistrationBean<>(transport, "/mcp");
        registration.setName("streamVaultMcpServlet");
        registration.setAsyncSupported(true);
        return registration;
    }

    @Bean
    FilterRegistrationBean<McpBearerTokenFilter> streamVaultMcpBearerFilter(McpTokenService tokenService) {
        FilterRegistrationBean<McpBearerTokenFilter> registration =
                new FilterRegistrationBean<>(new McpBearerTokenFilter(tokenService));
        registration.addUrlPatterns("/mcp");
        registration.setName("streamVaultMcpBearerFilter");
        registration.setAsyncSupported(true);
        registration.setOrder(0);
        return registration;
    }
}