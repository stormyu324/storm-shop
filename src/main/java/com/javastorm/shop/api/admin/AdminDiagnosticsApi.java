package com.javastorm.shop.api.admin;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 部署诊断（仅管理员）。部署到云负载均衡（如 Google Cloud）后面时，用来确认服务器认出的是顾客的真实 IP：
 * 用自己的电脑打开 /api/admin/diagnostics/client-ip，clientIp 应该是你自己的公网 IP；
 * 如果显示的是负载均衡或内网地址，说明 TRUSTED_PROXIES 没配对，限流和优惠码防试探会把所有顾客当成同一个人。
 */
@RestController
@RequestMapping("/api/admin/diagnostics")
public class AdminDiagnosticsApi {

    @GetMapping("/client-ip")
    public Map<String, Object> clientIp(HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        // 经过可信代理处理后服务器认定的访问者 IP（限流、防试探都按这个算）
        body.put("clientIp", request.getRemoteAddr());
        // 代理处理后剩下的原始转发头，排查用；可信代理会从中去掉自己的那一段
        body.put("xForwardedFor", request.getHeader("X-Forwarded-For"));
        body.put("scheme", request.getScheme());
        body.put("secure", request.isSecure());
        return body;
    }
}
