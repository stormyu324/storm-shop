package com.javastorm.shop;

import org.apache.catalina.Valve;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.RemoteIpValve;
import org.apache.catalina.valves.ValveBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 云负载均衡在公网地址上，默认不被信任，服务器会把负载均衡当成顾客，限流和优惠码防试探失效。
 * 设 TRUSTED_PROXIES 后，从 X-Forwarded-For 里取出负载均衡前面的真实顾客 IP，顾客自己伪造的前几段不予采信。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shop.demo-data=false",
        // 注解里的写法按 .properties 解析，反斜杠要再转义一次；环境变量里正常写一个反斜杠
        "TRUSTED_PROXIES=35\\\\.191\\\\.\\\\d{1,3}\\\\.\\\\d{1,3}|130\\\\.211\\\\.[0-3]\\\\.\\\\d{1,3}|34\\\\.120\\\\.0\\\\.10"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TrustedProxiesTest {

    @Autowired ServletWebServerApplicationContext context;
    @Autowired MockMvc mvc;

    private RemoteIpValve valve() {
        TomcatWebServer server = (TomcatWebServer) context.getWebServer();
        Valve[] valves = server.getTomcat().getEngine().getPipeline().getValves();
        return Arrays.stream(valves).filter(RemoteIpValve.class::isInstance).map(RemoteIpValve.class::cast)
                .findFirst().orElseThrow();
    }

    /** 用正在运行的 Tomcat 上的同一份配置，模拟一次经过负载均衡的请求，返回应用看到的访问者 IP。 */
    private String resolve(String peer, String forwardedFor) throws Exception {
        RemoteIpValve configured = valve();
        RemoteIpValve copy = new RemoteIpValve();
        copy.setInternalProxies(configured.getInternalProxies());
        copy.setTrustedProxies(configured.getTrustedProxies());
        copy.setRemoteIpHeader(configured.getRemoteIpHeader());
        copy.setProtocolHeader(configured.getProtocolHeader());
        AtomicReference<String> seen = new AtomicReference<>();
        copy.setNext(new ValveBase() {
            @Override
            public void invoke(Request request, Response response) {
                seen.set(request.getRemoteAddr());
            }
        });
        Request request = new Request(new Connector());
        request.setCoyoteRequest(new org.apache.coyote.Request());
        request.setRemoteAddr(peer);
        request.setRemoteHost(peer);
        request.getCoyoteRequest().getMimeHeaders().addValue("X-Forwarded-For").setString(forwardedFor);
        copy.invoke(request, null);
        return seen.get();
    }

    @Test
    void trustsGoogleLoadBalancerAndIgnoresSpoofedEntries() throws Exception {
        // Google 外部负载均衡发来的头形如 “顾客 IP, 负载均衡 IP”，连接来自 Google 前端（35.191.x.x）
        assertThat(resolve("35.191.10.20", "203.0.113.9, 34.120.0.10")).isEqualTo("203.0.113.9");
        // 顾客自己在头里塞了假地址：只采信负载均衡追加的那一段
        assertThat(resolve("35.191.10.20", "1.2.3.4, 203.0.113.9, 34.120.0.10")).isEqualTo("203.0.113.9");
        // 不是从负载均衡来的直连请求伪造头，不予理会
        assertThat(resolve("198.51.100.5", "203.0.113.9")).isEqualTo("198.51.100.5");
    }

    @Test
    void emptySettingTrustsNoPublicProxy() {
        RemoteIpValve v = new RemoteIpValve();
        v.setTrustedProxies("");
        assertThat(v.getTrustedProxies()).isNull();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminSeesResolvedClientIp() throws Exception {
        mvc.perform(get("/api/admin/diagnostics/client-ip").with(r -> {
                    r.setRemoteAddr("203.0.113.9");
                    return r;
                }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientIp").value("203.0.113.9"));
    }

    @Test
    @WithMockUser(roles = "SUPPORT")
    void onlyAdminsCanUseDiagnostics() throws Exception {
        mvc.perform(get("/api/admin/diagnostics/client-ip")).andExpect(status().isForbidden());
    }
}
