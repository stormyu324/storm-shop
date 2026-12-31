package com.javastorm.shop;

import com.javastorm.shop.domain.AfterSale;
import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.OrderItem;
import com.javastorm.shop.domain.OrderStatus;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.domain.ProductStatus;
import com.javastorm.shop.payment.StripePaymentService;
import com.javastorm.shop.repository.AfterSaleRepository;
import com.javastorm.shop.repository.OrderRepository;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.service.BusinessException;
import com.javastorm.shop.service.OrderCareService;
import com.javastorm.shop.service.OrderService;
import com.javastorm.shop.service.Pricing;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

/** 代码审查发现的问题：未付款订单申请退款、极低价换算成 0、退款结果不明确后改金额重试 / 隔天重复退款。 */
@SpringBootTest(properties = {"shop.mail.from=shop@example.invalid", "shop.demo-data=false", "shop.refunds.initial-delay-ms=3600000"})
@ActiveProfiles("test")
class ReviewBugFixesTest {
    @Autowired OrderCareService care;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orders;
    @Autowired ProductRepository products;
    @Autowired AfterSaleRepository cases;
    @MockBean StripePaymentService stripe;
    @MockBean JavaMailSender sender;

    private CustomerOrder order(OrderStatus state, LocalDateTime paidAt, String sessionId) {
        Product p = new Product();
        p.setName("Review fix");
        p.setSku(UUID.randomUUID().toString());
        p.setPrice(new BigDecimal("12.00"));
        p.setStock(8);
        p.setStatus(ProductStatus.ON_SALE);
        products.saveAndFlush(p);
        CustomerOrder o = new CustomerOrder();
        o.setOrderNo(UUID.randomUUID().toString().replace("-", ""));
        o.setCustomerName("T");
        o.setPhone("12345678");
        o.setAddress("A");
        o.setEmail(UUID.randomUUID() + "@example.invalid");
        o.setCountry("CN");
        o.setStatus(state);
        o.addItem(new OrderItem(p, "Review fix", new BigDecimal("12.00"), 2));
        o.setPaidAt(paidAt);
        o.setPaymentSessionId(sessionId);
        return orders.saveAndFlush(o);
    }

    @Test
    void unpaidOfflineOrderCannotRequestRefundAndStillAutoCancels() {
        CustomerOrder unpaid = order(OrderStatus.PLACED, null, null);
        assertThatThrownBy(() -> care.request(unpaid.getId(), "never paid"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("还没有付款记录");
        assertThat(orderService.cancelStaleOffline(unpaid.getId())).isTrue();

        CustomerOrder paidOffline = order(OrderStatus.PLACED, LocalDateTime.now(), null);
        assertThat(care.request(paidOffline.getId(), "broken").state()).isEqualTo("REQUESTED");
    }

    @Test
    void existingCaseOnUnpaidOrderCannotBeApproved() {
        CustomerOrder unpaid = order(OrderStatus.PLACED, null, null);
        AfterSale legacy = new AfterSale();
        legacy.setOrderId(unpaid.getId());
        legacy.setReason("opened before the fix");
        cases.saveAndFlush(legacy);
        assertThatThrownBy(() -> care.decide(unpaid.getId(), legacy.getId(), "APPROVE", null, null, false, Map.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("还没有付款记录");
        care.decide(unpaid.getId(), legacy.getId(), "REJECT", "not paid", null, false, Map.of());
        assertThat(cases.findById(legacy.getId()).orElseThrow().getState()).isEqualTo("REJECTED");
    }

    @Test
    void tinyPricesNeverConvertToFree() {
        Pricing pricing = new Pricing(new BigDecimal("7.10"), new BigDecimal("7.80"));
        Product cheap = new Product();
        cheap.setPrice(new BigDecimal("0.03"));
        assertThat(pricing.price(cheap, Currency.USD)).isEqualByComparingTo("0.01");
        assertThat(pricing.price(cheap, Currency.EUR)).isEqualByComparingTo("0.01");
        assertThat(pricing.convert(BigDecimal.ZERO, Currency.USD)).isEqualByComparingTo("0");
        assertThat(pricing.convert(new BigDecimal("71.00"), Currency.USD)).isEqualByComparingTo("10.00");
    }

    @Test
    void ambiguousRefundFailureKeepsItsAmountOnReapproval() {
        CustomerOrder paid = order(OrderStatus.PAID, LocalDateTime.now(), "cs_review");
        AfterSale a = new AfterSale();
        a.setOrderId(paid.getId());
        a.setReason("broken");
        a.setState("FAILED");
        a.setRefundAmount(new BigDecimal("10.00"));
        a.setProviderFailed(false);
        cases.saveAndFlush(a);
        assertThatThrownBy(() -> care.decide(paid.getId(), a.getId(), "APPROVE", null, new BigDecimal("8.00"), false, Map.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能修改金额");
        care.decide(paid.getId(), a.getId(), "APPROVE", null, new BigDecimal("10.00"), false, Map.of());
        AfterSale saved = cases.findById(a.getId()).orElseThrow();
        assertThat(saved.getState()).isEqualTo("PROCESSING");
        assertThat(saved.getRefundAmount()).isEqualByComparingTo("10.00");
        // 不留下“退款中”的售后单，免得同一测试上下文里其他测试的定时退款任务处理到它
        cases.delete(saved);
    }

    @Test
    void stripeRefundReusesAnEarlierRefundForTheSameRequest() throws IOException {
        AtomicInteger creates = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/checkout/sessions/cs_1", ex -> reply(ex,
                "{\"id\":\"cs_1\",\"object\":\"checkout.session\",\"client_reference_id\":\"ORD1\","
                        + "\"payment_status\":\"paid\",\"payment_intent\":\"pi_1\"}"));
        server.createContext("/v1/refunds", ex -> {
            if ("POST".equals(ex.getRequestMethod())) {
                creates.incrementAndGet();
                reply(ex, "{\"id\":\"re_new\",\"object\":\"refund\",\"status\":\"pending\",\"metadata\":{}}");
            } else {
                reply(ex, "{\"object\":\"list\",\"url\":\"/v1/refunds\",\"has_more\":false,\"data\":["
                        + "{\"id\":\"re_old\",\"object\":\"refund\",\"status\":\"succeeded\",\"metadata\":{\"after_sale_id\":\"7\"}}]}");
            }
        });
        server.start();
        try {
            StripePaymentService real = new StripePaymentService("sk_test_review", "", "USD",
                    "http://127.0.0.1:" + server.getAddress().getPort());
            CustomerOrder o = new CustomerOrder();
            o.setOrderNo("ORD1");
            o.setPaymentSessionId("cs_1");

            var reused = real.refund(o, new BigDecimal("5.00"), "7", null);
            assertThat(reused.id()).isEqualTo("re_old");
            assertThat(creates.get()).isZero();

            var created = real.refund(o, new BigDecimal("5.00"), "8", null);
            assertThat(created.id()).isEqualTo("re_new");
            assertThat(creates.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectedRefundCanBeReapprovedWithALowerAmount() {
        CustomerOrder paid = order(OrderStatus.PAID, LocalDateTime.now(), "cs_rejected");
        Long id = care.request(paid.getId(), "broken").id();
        care.decide(paid.getId(), id, "APPROVE", null, new BigDecimal("24.00"), false, Map.of());
        when(stripe.refund(any(), any(), eq(id.toString()), isNull()))
                .thenReturn(new StripePaymentService.RefundState(null, "failed"));
        care.processRefunds();
        assertThat(cases.findById(id).orElseThrow().getState()).isEqualTo("FAILED");

        care.decide(paid.getId(), id, "APPROVE", null, new BigDecimal("14.00"), false, Map.of());
        when(stripe.refund(any(), any(), eq(id + "-retry-1"), isNull()))
                .thenReturn(new StripePaymentService.RefundState("re_lower", "succeeded"));
        care.processRefunds();
        AfterSale done = cases.findById(id).orElseThrow();
        assertThat(done.getState()).isEqualTo("SUCCEEDED");
        assertThat(done.getRefundAmount()).isEqualByComparingTo("14.00");
        assertThat(orders.findById(paid.getId()).orElseThrow().getRefundedAmount()).isEqualByComparingTo("14.00");
    }

    @Test
    void refundAlreadyMadeOnThePlatformCanBeConfirmedWithEvidence() {
        CustomerOrder paid = order(OrderStatus.PAID, LocalDateTime.now(), "cs_dashboard");
        AfterSale a = new AfterSale();
        a.setOrderId(paid.getId());
        a.setReason("broken");
        a.setState("FAILED");
        a.setRefundAmount(new BigDecimal("24.00"));
        cases.saveAndFlush(a);
        assertThatThrownBy(() -> care.decide(paid.getId(), a.getId(), "CONFIRM_MANUAL", " "))
                .isInstanceOf(BusinessException.class);
        care.decide(paid.getId(), a.getId(), "CONFIRM_MANUAL", "re_from_dashboard");
        assertThat(cases.findById(a.getId()).orElseThrow().getState()).isEqualTo("SUCCEEDED");
        assertThat(orders.findById(paid.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.REFUNDED);
    }

    @Test
    void stripeRejectionIsAFailureButOutagesAndConflictsStayAmbiguous() throws IOException {
        AtomicReference<String> type = new AtomicReference<>("invalid_request_error");
        AtomicInteger status = new AtomicInteger(400);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/checkout/sessions/cs_1", ex -> reply(ex,
                "{\"id\":\"cs_1\",\"object\":\"checkout.session\",\"client_reference_id\":\"ORD1\","
                        + "\"payment_status\":\"paid\",\"payment_intent\":\"pi_1\"}"));
        server.createContext("/v1/refunds", ex -> {
            if ("POST".equals(ex.getRequestMethod())) {
                reply(ex, status.get(), "{\"error\":{\"type\":\"" + type.get() + "\",\"message\":\"no\"}}");
            } else {
                reply(ex, "{\"object\":\"list\",\"url\":\"/v1/refunds\",\"has_more\":false,\"data\":[]}");
            }
        });
        server.start();
        try {
            StripePaymentService real = new StripePaymentService("sk_test_review", "", "USD",
                    "http://127.0.0.1:" + server.getAddress().getPort());
            CustomerOrder o = new CustomerOrder();
            o.setOrderNo("ORD1");
            o.setPaymentSessionId("cs_1");
            assertThat(real.refund(o, new BigDecimal("5.00"), "9", null))
                    .isEqualTo(new StripePaymentService.RefundState(null, "failed"));

            type.set("idempotency_error");
            assertThatThrownBy(() -> real.refund(o, new BigDecimal("5.00"), "9", null))
                    .isInstanceOf(BusinessException.class);
            type.set("api_error");
            status.set(500);
            assertThatThrownBy(() -> real.refund(o, new BigDecimal("5.00"), "9", null))
                    .isInstanceOf(BusinessException.class);
        } finally {
            server.stop(0);
        }
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, String body) throws IOException {
        reply(ex, 200, body);
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
