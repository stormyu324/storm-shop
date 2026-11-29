package com.javastorm.shop;

import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.OrderItem;
import com.javastorm.shop.domain.OrderStatus;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.domain.ProductStatus;
import com.javastorm.shop.repository.InvoiceRequestRepository;
import com.javastorm.shop.repository.OrderRepository;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.repository.TaxRateRepository;
import com.javastorm.shop.service.BusinessException;
import com.javastorm.shop.service.InvoiceService;
import com.javastorm.shop.service.TaxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 第 5 阶段：销售税（后台税率表、按州计税、下单计入总额）和发票（申请、上传、下载、退回）。 */
@SpringBootTest(properties = {"shop.mail.from=shop@example.invalid", "shop.demo-data=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaxAndInvoiceTest {

    @Autowired TaxService taxes;
    @Autowired TaxRateRepository rates;
    @Autowired InvoiceService invoices;
    @Autowired InvoiceRequestRepository invoiceRequests;
    @Autowired OrderRepository orders;
    @Autowired ProductRepository products;
    @Autowired MockMvc mvc;
    @MockBean JavaMailSender sender;

    static final byte[] PDF = "%PDF-1.4\n%test invoice\n".getBytes(StandardCharsets.US_ASCII);

    @BeforeEach
    void cleanRates() {
        invoiceRequests.deleteAll();
        rates.deleteAll();
    }

    @Test
    void stateRatesNeedAStateAndOptionallyTaxShipping() {
        taxes.save(null, "US", "CA", new BigDecimal("0.0725"), false, true);
        taxes.save(null, "US", "NY", new BigDecimal("0.08"), true, true);

        TaxService.Tax noState = taxes.quote("US", null, new BigDecimal("100.00"), new BigDecimal("10.00"));
        assertThat(noState.regionRequired()).isTrue();
        assertThat(noState.amount()).isEqualByComparingTo("0");
        assertThatThrownBy(() -> taxes.forOrder("US", "", new BigDecimal("100"), BigDecimal.TEN))
                .isInstanceOf(BusinessException.class).hasMessageContaining("州");

        assertThat(taxes.quote("US", "ca", new BigDecimal("100.00"), new BigDecimal("10.00")).amount())
                .isEqualByComparingTo("7.25");
        // 纽约运费也计税：(100 + 10) × 8%
        assertThat(taxes.quote("US", "NY", new BigDecimal("100.00"), new BigDecimal("10.00")).amount())
                .isEqualByComparingTo("8.80");
        // 没配置税率的国家不加税
        assertThat(taxes.quote("CN", null, new BigDecimal("100"), BigDecimal.TEN).amount()).isEqualByComparingTo("0");
    }

    @Test
    void invalidOrDuplicateRatesAreRejected() {
        taxes.save(null, "US", "CA", new BigDecimal("0.0725"), false, true);
        assertThatThrownBy(() -> taxes.save(null, "US", "CA", new BigDecimal("0.07"), false, true))
                .hasMessageContaining("已经设置过");
        assertThatThrownBy(() -> taxes.save(null, "US", "TX", new BigDecimal("7.25"), false, true))
                .hasMessageContaining("0.0725");
        assertThatThrownBy(() -> taxes.save(null, "XX", null, new BigDecimal("0.1"), false, true))
                .hasMessageContaining("国家代码");
    }

    @Test
    void apiOrderAddsSalesTaxToTheTotal() throws Exception {
        taxes.save(null, "US", "CA", new BigDecimal("0.0725"), false, true);
        Product p = new Product();
        p.setName("Tax test");
        p.setSku("TAX-" + UUID.randomUUID());
        p.setPrice(new BigDecimal("71.00"));
        p.setStock(10);
        p.setStatus(ProductStatus.ON_SALE);
        p = products.saveAndFlush(p);
        String body = "{\"currency\":\"USD\",\"customerName\":\"Jane\",\"phone\":\"4155550100\",\"address\":\"1 Market St\","
                + "\"country\":\"US\",%s\"email\":\"jane@example.invalid\",\"items\":[{\"productId\":" + p.getId() + ",\"quantity\":2}]}";

        // 按州收税的国家没填州：拒绝下单，避免少收税
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(String.format(body, "")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("州")));

        String created = mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON)
                        .content(String.format(body, "\"region\":\"CA\",")))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String orderNo = created.replaceAll(".*\"orderNo\":\"([^\"]+)\".*", "$1");
        CustomerOrder o = orders.findByOrderNo(orderNo).orElseThrow();
        BigDecimal expectedTax = o.getItemsTotal().subtract(o.getDiscountAmount())
                .multiply(new BigDecimal("0.0725")).setScale(2, RoundingMode.HALF_UP);
        assertThat(o.getTaxAmount()).isEqualByComparingTo(expectedTax).isPositive();
        assertThat(o.getShipRegion()).isEqualTo("CA");
        assertThat(o.getTotal()).isEqualByComparingTo(
                o.getItemsTotal().subtract(o.getDiscountAmount()).add(o.getShippingFee()).add(expectedTax));
    }

    @Test
    @WithMockUser(roles = "SUPPORT")
    void supportStaffCannotEditTaxRates() throws Exception {
        mvc.perform(get("/api/admin/tax-rates")).andExpect(status().isForbidden());
    }

    private CustomerOrder paidOrder(boolean paid) {
        Product p = new Product();
        p.setName("Invoice test");
        p.setSku("INV-" + UUID.randomUUID());
        p.setPrice(new BigDecimal("50.00"));
        p.setStock(5);
        p.setStatus(ProductStatus.ON_SALE);
        products.saveAndFlush(p);
        CustomerOrder o = new CustomerOrder();
        o.setOrderNo(UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        o.setCustomerName("张三");
        o.setPhone("13800000000");
        o.setAddress("北京市测试路 1 号");
        o.setEmail("invoice@example.invalid");
        o.setCountry("CN");
        o.setCurrency(Currency.CNY);
        o.setStatus(paid ? OrderStatus.PAID : OrderStatus.PLACED);
        if (paid) {
            o.setPaidAt(LocalDateTime.now());
        }
        o.addItem(new OrderItem(p, "Invoice test", new BigDecimal("50.00"), 1));
        return orders.saveAndFlush(o);
    }

    private static MockHttpSession customer(CustomerOrder o) {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("customerOrderId", o.getId());
        session.setAttribute("customerOrderExpiry", Instant.now().plusSeconds(600));
        return session;
    }

    @Test
    void invoiceRequestRules() {
        CustomerOrder unpaid = paidOrder(false);
        assertThatThrownBy(() -> invoices.request(unpaid.getId(), "PERSONAL", "张三", null, "a@example.invalid"))
                .hasMessageContaining("付款后");
        CustomerOrder o = paidOrder(true);
        assertThatThrownBy(() -> invoices.request(o.getId(), "COMPANY", "某某公司", "", "a@example.invalid"))
                .hasMessageContaining("纳税人识别号");
        var v = invoices.request(o.getId(), "COMPANY", "某某科技有限公司", "91310000mA1abcde2x", "finance@example.invalid");
        assertThat(v.state()).isEqualTo("REQUESTED");
        assertThat(v.taxNo()).isEqualTo("91310000MA1ABCDE2X");
    }

    @Test
    @WithMockUser(roles = "SUPPORT")
    void customerRequestsSupportUploadsCustomerDownloads() throws Exception {
        CustomerOrder o = paidOrder(true);
        MockHttpSession session = customer(o);

        mvc.perform(post("/api/customer/orders/current/invoice").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"titleType\":\"PERSONAL\",\"title\":\"张三\",\"email\":\"zhang@example.invalid\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("REQUESTED"));
        Long id = invoiceRequests.findByOrderId(o.getId()).orElseThrow().getId();
        mvc.perform(get("/api/customer/orders/current/invoice/file").session(session))
                .andExpect(status().isUnprocessableEntity());

        mvc.perform(get("/api/admin/invoices").param("state", "REQUESTED"))
                .andExpect(jsonPath("$.items[0].orderNo").value(o.getOrderNo()));
        // 不是 PDF 的文件被拒绝
        mvc.perform(multipart("/api/admin/invoices/" + id + "/file").file(
                        new MockMultipartFile("file", "x.pdf", "application/pdf", "hello".getBytes())).with(csrf()))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(multipart("/api/admin/invoices/" + id + "/file").file(
                        new MockMultipartFile("file", "发票.pdf", "application/pdf", PDF)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ISSUED"));

        mvc.perform(get("/api/customer/orders/current").session(session))
                .andExpect(jsonPath("$.invoice.state").value("ISSUED"))
                .andExpect(jsonPath("$.invoice.fileName").value("发票.pdf"));
        mvc.perform(get("/api/customer/orders/current/invoice/file").session(session))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(content().bytes(PDF));
        // 已开具的不能再改
        mvc.perform(post("/api/customer/orders/current/invoice").with(csrf()).session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"titleType\":\"PERSONAL\",\"title\":\"李四\",\"email\":\"zhang@example.invalid\"}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void rejectedRequestCanBeCorrectedAndResubmitted() {
        CustomerOrder o = paidOrder(true);
        var v = invoices.request(o.getId(), "PERSONAL", "张三", null, "zhang@example.invalid");
        assertThatThrownBy(() -> invoices.reject(v.id(), " ")).hasMessageContaining("退回原因");
        assertThat(invoices.reject(v.id(), "抬头请写全名").state()).isEqualTo("REJECTED");
        var again = invoices.request(o.getId(), "PERSONAL", "张三丰", null, "zhang@example.invalid");
        assertThat(again.state()).isEqualTo("REQUESTED");
        assertThat(again.title()).isEqualTo("张三丰");
        assertThat(again.note()).isNull();
    }
}
