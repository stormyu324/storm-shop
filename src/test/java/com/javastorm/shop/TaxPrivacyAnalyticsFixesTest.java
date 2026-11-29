package com.javastorm.shop;

import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.MemberAccount;
import com.javastorm.shop.domain.OrderItem;
import com.javastorm.shop.domain.OrderStatus;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.domain.ProductStatus;
import com.javastorm.shop.repository.InvoiceRequestRepository;
import com.javastorm.shop.repository.MemberRepository;
import com.javastorm.shop.repository.OrderRepository;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.repository.TaxRateRepository;
import com.javastorm.shop.service.AnalyticsService;
import com.javastorm.shop.service.BusinessException;
import com.javastorm.shop.service.InvoiceService;
import com.javastorm.shop.service.MemberPrivacyService;
import com.javastorm.shop.service.TaxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 第 5 阶段审查发现的问题：乱填州逃税、注销不处理发票、报表收入含税且漏算部分退款。 */
@SpringBootTest(properties = {"shop.mail.from=shop@example.invalid", "shop.demo-data=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaxPrivacyAnalyticsFixesTest {

    @Autowired TaxService taxes;
    @Autowired TaxRateRepository rates;
    @Autowired InvoiceService invoices;
    @Autowired InvoiceRequestRepository invoiceRequests;
    @Autowired MemberPrivacyService privacy;
    @Autowired MemberRepository members;
    @Autowired OrderRepository orders;
    @Autowired ProductRepository products;
    @Autowired AnalyticsService analytics;
    @Autowired MockMvc mvc;
    @MockBean JavaMailSender sender;

    @BeforeEach
    void clean() {
        invoiceRequests.deleteAll();
        rates.deleteAll();
    }

    @Test
    void madeUpStateCodeCannotDodgeSalesTax() {
        taxes.save(null, "US", "CA", new BigDecimal("0.0725"), false, true);

        TaxService.Tax fake = taxes.quote("US", "XX", new BigDecimal("100"), BigDecimal.ZERO);
        assertThat(fake.regionRequired()).isTrue();
        assertThatThrownBy(() -> taxes.forOrder("US", "XX", new BigDecimal("100"), BigDecimal.ZERO))
                .isInstanceOf(BusinessException.class).hasMessageContaining("正确代码");

        // 真实存在但没设税率的州（俄勒冈不收销售税）：不加税，可以下单
        TaxService.Tax oregon = taxes.forOrder("US", "or", new BigDecimal("100"), BigDecimal.ZERO);
        assertThat(oregon.amount()).isEqualByComparingTo("0");
        assertThat(oregon.regionRequired()).isFalse();
        assertThat(taxes.forOrder("US", "CA", new BigDecimal("100"), BigDecimal.ZERO).amount()).isEqualByComparingTo("7.25");

        // 后台也不能给不存在的州设税率；没有内置州表的国家不核对
        assertThatThrownBy(() -> taxes.save(null, "US", "ZZ", new BigDecimal("0.05"), false, true))
                .hasMessageContaining("不是 US 的州");
        assertThat(taxes.save(null, "IN", "MH", new BigDecimal("0.18"), false, true).getRegion()).isEqualTo("MH");
    }

    @Test
    void regionsApiListsUsStatesForCheckout() throws Exception {
        mvc.perform(get("/api/regions").param("country", "US"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code=='CA')].name").value("California"))
                .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThan(50)));
        mvc.perform(get("/api/regions").param("country", "CN")).andExpect(jsonPath("$.length()").value(0));
    }

    private CustomerOrder order(String email, OrderStatus state) {
        Product p = new Product();
        p.setName("Fix test");
        p.setSku("FIX-" + UUID.randomUUID());
        p.setPrice(new BigDecimal("100.00"));
        p.setStock(5);
        p.setStatus(ProductStatus.ON_SALE);
        products.saveAndFlush(p);
        CustomerOrder o = new CustomerOrder();
        o.setOrderNo(UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        o.setCustomerName("张三");
        o.setPhone("13800000000");
        o.setAddress("北京市测试路 1 号");
        o.setEmail(email);
        o.setCountry("CN");
        o.setCurrency(Currency.CNY);
        o.setStatus(state);
        o.setPaidAt(LocalDateTime.now());
        o.addItem(new OrderItem(p, "Fix test", new BigDecimal("100.00"), 1));
        return orders.saveAndFlush(o);
    }

    @Test
    void accountDeletionHandlesInvoicesAndExportIncludesThem() {
        String email = "inv-" + UUID.randomUUID() + "@example.invalid";
        MemberAccount m = new MemberAccount();
        m.setEmail(email);
        m = members.saveAndFlush(m);
        CustomerOrder issued = order(email, OrderStatus.COMPLETED);
        CustomerOrder pending = order(email, OrderStatus.COMPLETED);
        var i1 = invoices.request(issued.getId(), "PERSONAL", "张三", null, email);
        invoices.issue(i1.id(), "invoice.pdf", "%PDF-1.4 test".getBytes(StandardCharsets.US_ASCII));
        invoices.request(pending.getId(), "PERSONAL", "张三", null, email);

        @SuppressWarnings("unchecked")
        var exported = (List<Map<String, Object>>) privacy.export(m.getId()).get("orders");
        assertThat(exported).allSatisfy(o -> assertThat(o).containsKey("invoice"));

        privacy.delete(m.getId());

        // 已开具的发票是税务凭证：保留，抹去邮箱；没开具的申请删除
        var kept = invoiceRequests.findByOrderId(issued.getId()).orElseThrow();
        assertThat(kept.getState()).isEqualTo("ISSUED");
        assertThat(kept.getEmail()).isEqualTo("-");
        assertThat(invoiceRequests.findByOrderId(pending.getId())).isEmpty();
    }

    @Test
    void analyticsExcludesSalesTaxAndCountsPartialRefunds() {
        var before = cny();
        CustomerOrder o = order("analytics@example.invalid", OrderStatus.PAID);
        o.applyTax(new BigDecimal("8.00"));          // 总额 108.00，其中税 8.00
        o.setRefundedAmount(new BigDecimal("54.00")); // 部分退款一半
        orders.saveAndFlush(o);

        var after = cny();
        assertThat(after.paid().subtract(before.paid())).isEqualByComparingTo("100.00");
        // 退回的 54.00 里按比例有 4.00 是税，收入部分 50.00
        assertThat(after.refunded().subtract(before.refunded())).isEqualByComparingTo("50.00");
        assertThat(after.net()).isEqualByComparingTo(after.paid().subtract(after.refunded()));
    }

    private AnalyticsService.Summary cny() {
        return analytics.report(LocalDate.now(), LocalDate.now()).stream()
                .filter(s -> s.currency() == Currency.CNY).findFirst().orElseThrow();
    }
}
