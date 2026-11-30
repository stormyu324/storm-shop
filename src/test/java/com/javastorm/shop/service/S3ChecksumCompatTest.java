package com.javastorm.shop.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Google Cloud Storage 等 S3 兼容存储不支持新版 AWS SDK 默认附加的 CRC32 校验头和 aws-chunked 分块上传。
 * 用本机 HTTP 服务假扮存储端点，确认上传请求是普通的 PUT，不带这些头。
 */
class S3ChecksumCompatTest {

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void uploadsWithoutDefaultChecksumHeaders() throws Exception {
        AtomicReference<Map<String, List<String>>> headers = new AtomicReference<>();
        AtomicReference<byte[]> body = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            headers.set(ex.getRequestHeaders());
            path.set(ex.getRequestURI().getPath());
            body.set(ex.getRequestBody().readAllBytes());
            ex.getResponseHeaders().add("ETag", "\"abc\"");
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.start();

        S3ImageStorageBackend backend = new S3ImageStorageBackend(
                "http://127.0.0.1:" + server.getAddress().getPort(), "auto", "shop-images",
                "GOOG1TESTACCESSKEY", "test-secret", "https://cdn.example.com", true, "storm-shop");
        byte[] bytes = "fake-png-bytes".getBytes(StandardCharsets.US_ASCII);

        String url = backend.put("products/a.png", bytes, "image/png");

        assertThat(url).isEqualTo("https://cdn.example.com/storm-shop/products/a.png");
        assertThat(path.get()).isEqualTo("/shop-images/storm-shop/products/a.png");
        assertThat(body.get()).isEqualTo(bytes);
        Map<String, List<String>> h = headers.get();
        assertThat(h.keySet()).noneMatch(k -> k.toLowerCase().startsWith("x-amz-checksum-"));
        assertThat(h.keySet()).noneMatch(k -> k.equalsIgnoreCase("x-amz-sdk-checksum-algorithm"));
        assertThat(h.keySet()).noneMatch(k -> k.equalsIgnoreCase("x-amz-trailer"));
        assertThat(h.getOrDefault("Content-encoding", List.of())).noneMatch(v -> v.contains("aws-chunked"));
    }
}
