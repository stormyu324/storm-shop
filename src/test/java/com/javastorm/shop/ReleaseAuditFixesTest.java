package com.javastorm.shop;

import com.javastorm.shop.domain.AfterSale;
import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.OrderItem;
import com.javastorm.shop.domain.OrderStatus;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.domain.ProductStatus;
import com.javastorm.shop.repository.AfterSaleRepository;
import com.javastorm.shop.repository.OrderRepository;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.service.BusinessException;
import com.javastorm.shop.service.InvoiceService;
import com.javastorm.shop.service.OrderCareService;
import com.javastorm.shop.service.TaxService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"shop.demo-data=false", "shop.refunds.initial-delay-ms=3600000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReleaseAuditFixesTest {

    @Autowired OrderCareService care;
    @Autowired InvoiceService invoices;
    @Autowired TaxService taxes;
    @Autowired OrderRepository orders;
    @Autowired ProductRepository products;
    @Autowired AfterSaleRepository afterSales;
    @Autowired MockMvc mvc;

    private CustomerOrder paidOrder(BigDecimal price, boolean online) {
        Product p = new Product();
        p.setName("Audit item");
        p.setSku("AUD-" + UUID.randomUUID());
        p.setPrice(price);
        p.setStock(20);
        p.setStatus(ProductStatus.ON_SALE);
        p = products.saveAndFlush(p);

        CustomerOrder o = new CustomerOrder();
        o.setOrderNo(UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        o.setCustomerName("Tester");
        o.setPhone("13800138000");
        o.setAddress("123 Main St");
        o.setEmail("audit-" + UUID.randomUUID() + "@example.invalid");
        o.setCountry("US");
        o.setCurrency(Currency.USD);
        o.setStatus(OrderStatus.PAID);
        o.setPaidAt(LocalDateTime.now());
        if (online) {
            o.setPaymentSessionId("cs_test_" + UUID.randomUUID());
        }
        o.addItem(new OrderItem(p, "Audit item", price, 1));
        return orders.saveAndFlush(o);
    }

    @Test
    void ambiguousRefundFailureCannotChangeAmountOnRetryButProviderFailureCan() {
        CustomerOrder order = paidOrder(new BigDecimal("50.00"), true);
        var created = care.request(order.getId(), "Damaged");
        care.decide(order.getId(), created.id(), "APPROVE", "", new BigDecimal("20.00"), false, Map.of());

        // 模拟网络超时等模糊失败（providerFailed=false，不能换幂等键）
        AfterSale c = afterSales.findById(created.id()).orElseThrow();
        c.setState("FAILED");
        c.setProviderFailed(false);
        afterSales.saveAndFlush(c);

        assertThatThrownBy(() -> care.decide(
                order.getId(), created.id(), "APPROVE", "retry", new BigDecimal("15.00"), false, Map.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能修改退款金额");

        // 原金额重试允许通过，且沿用原 generation=0
        care.decide(order.getId(), created.id(), "APPROVE", "retry same", new BigDecimal("20.00"), false, Map.of());
        AfterSale retried = afterSales.findById(created.id()).orElseThrow();
        assertThat(retried.getState()).isEqualTo("PROCESSING");
        assertThat(retried.getRefundGeneration()).isZero();

        // 模拟支付平台明确失败（providerFailed=true，会递增 generation 换新幂等键）
        retried.setState("FAILED");
        retried.setProviderFailed(true);
        afterSales.saveAndFlush(retried);

        care.decide(order.getId(), created.id(), "APPROVE", "new amount", new BigDecimal("15.00"), false, Map.of());
        AfterSale updated = afterSales.findById(created.id()).orElseThrow();
        assertThat(updated.getState()).isEqualTo("PROCESSING");
        assertThat(updated.getRefundGeneration()).isEqualTo(1);
        assertThat(updated.getRefundAmount()).isEqualByComparingTo("15.00");

        // 清理测试遗留的 PROCESSING 记录，避免共享内存库影响其他测试的 processRefunds()
        updated.setState("SUCCEEDED");
        afterSales.saveAndFlush(updated);
    }

    @Test
    void cannotIssueInvoiceAfterOrderIsRefunded() {
        CustomerOrder order = paidOrder(new BigDecimal("30.00"), false);
        var req = invoices.request(order.getId(), "PERSONAL", "Alice", null, order.getEmail());

        order.setStatus(OrderStatus.REFUNDED);
        orders.saveAndFlush(order);

        byte[] fakePdf = "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        assertThatThrownBy(() -> invoices.issue(req.id(), "inv.pdf", fakePdf))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("全额退款");
    }

    @Test
    void orderApiIncludesTaxAmountAndPaymentProviderInIdempotencyFingerprint() throws Exception {
        var taxRate = taxes.save(null, "US", "NV", new BigDecimal("0.1000"), false, true);
        try {
            Product p = new Product();
            p.setName("Taxed Mug");
            p.setSku("TAX-" + UUID.randomUUID());
            p.setPrice(new BigDecimal("100.00"));
            p.setPriceUsd(new BigDecimal("100.00"));
            p.setStock(10);
            p.setStatus(ProductStatus.ON_SALE);
            p = products.saveAndFlush(p);

            String body = """
                    {
                      "customerName": "Alice",
                      "phone": "13800138000",
                      "country": "US",
                      "region": "NV",
                      "address": "100 Las Vegas Blvd",
                      "currency": "USD",
                      "items": [{"productId": %d, "quantity": 1}]
                    }
                    """.formatted(p.getId());
            String key = "audit-key-" + UUID.randomUUID();

            mvc.perform(post("/api/orders")
                            .param("paymentProvider", "stripe")
                            .header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.itemsTotal").value(100.00))
                    .andExpect(jsonPath("$.taxAmount").value(10.00))
                    .andExpect(jsonPath("$.total").value(110.00));

            // 同一个 Idempotency-Key 但换了 paymentProvider，必须被识别为内容不同（409）
            mvc.perform(post("/api/orders")
                            .param("paymentProvider", "paypal")
                            .header("Idempotency-Key", key)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isConflict());
        } finally {
            taxes.delete(taxRate.getId());
        }
    }
}
