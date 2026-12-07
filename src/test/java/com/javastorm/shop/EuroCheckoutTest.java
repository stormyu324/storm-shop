package com.javastorm.shop;

import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.domain.ProductStatus;
import com.javastorm.shop.repository.OrderRepository;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.service.Pricing;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 欧元结账：英文前台可切换欧元，价格优先用欧元售价，没填按汇率换算；下单、付款都用欧元。 */
@SpringBootTest(properties = {"shop.demo-data=false", "shop.cny-per-eur=8.00"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EuroCheckoutTest {

    @Autowired MockMvc mvc;
    @Autowired Pricing pricing;
    @Autowired ProductRepository products;
    @Autowired OrderRepository orders;

    private Product fixed;
    private Product converted;

    private Product product(String name, String titleEn, String priceEur) {
        Product p = new Product();
        p.setName(name);
        p.setTitleEn(titleEn);
        p.setSku("EUR-" + UUID.randomUUID());
        p.setPrice(new BigDecimal("100.00"));
        p.setOriginalPrice(new BigDecimal("200.00"));
        p.setPriceEur(priceEur == null ? null : new BigDecimal(priceEur));
        p.setStock(10);
        p.setStatus(ProductStatus.ON_SALE);
        return products.saveAndFlush(p);
    }

    @BeforeEach
    void setUp() {
        fixed = product("宠物牵引绳", "Dog Leash", "12.50");
        converted = product("宠物逗猫棒", "Cat Teaser", null);
    }

    @Test
    void pricesUseEuroPriceOrConvertAtRate() {
        assertThat(pricing.price(fixed, Currency.EUR)).isEqualByComparingTo("12.50");
        // 划线价按欧元售价同比例：200 / 100 × 12.50
        assertThat(pricing.originalPrice(fixed, Currency.EUR)).isEqualByComparingTo("25.00");
        // 没填欧元售价：100 元 ÷ 8.00
        assertThat(pricing.price(converted, Currency.EUR)).isEqualByComparingTo("12.50");
        assertThat(pricing.originalPrice(converted, Currency.EUR)).isEqualByComparingTo("25.00");
        assertThat(pricing.format(new BigDecimal("1234.5"), Currency.EUR)).isEqualTo("€1,234.50");
        // 人民币、美元不受影响
        assertThat(pricing.price(fixed, Currency.CNY)).isEqualByComparingTo("100.00");
    }

    @Test
    void englishStoreSwitchesToEuroAndRemembersIt() throws Exception {
        String path = "/products/" + fixed.getId();
        // 默认美元，页头提供切到欧元的链接
        mvc.perform(get(path).param("lang", "en"))
                .andExpect(content().string(containsString("$")))
                .andExpect(content().string(containsString("?cur=EUR")));

        MvcResult switched = mvc.perform(get(path).param("lang", "en").param("cur", "EUR"))
                .andExpect(cookie().value("shop_cur", "EUR"))
                .andExpect(cookie().httpOnly("shop_cur", true))
                .andExpect(content().string(containsString("€12.50")))
                .andExpect(content().string(containsString("?cur=USD")))
                .andReturn();

        // 之后的访问记住欧元
        Cookie lang = switched.getResponse().getCookie("shop_lang");
        Cookie cur = switched.getResponse().getCookie("shop_cur");
        mvc.perform(get(path).cookie(lang, cur))
                .andExpect(content().string(containsString("€12.50")));

        // 中文前台固定人民币，不显示币种切换
        mvc.perform(get(path).param("lang", "zh").cookie(cur))
                .andExpect(content().string(containsString("¥100.00")))
                .andExpect(content().string(not(containsString("€12.50"))))
                .andExpect(content().string(not(containsString("?cur=EUR"))));

        // 不认识的币种忽略
        mvc.perform(get(path).param("lang", "en").param("cur", "GBP"))
                .andExpect(cookie().doesNotExist("shop_cur"));
    }

    @Test
    void apiOrderInEuros() throws Exception {
        mvc.perform(get("/api/products/" + fixed.getId()).param("currency", "EUR"))
                .andExpect(jsonPath("$.price").value(12.50))
                .andExpect(jsonPath("$.currency").value("EUR"));

        String body = "{\"currency\":\"EUR\",\"customerName\":\"Anna Schmidt\",\"phone\":\"+49 30 1234567\","
                + "\"address\":\"Berlin\",\"country\":\"DE\",\"email\":\"anna@example.invalid\","
                + "\"items\":[{\"productId\":" + fixed.getId() + ",\"quantity\":2},"
                + "{\"productId\":" + converted.getId() + ",\"quantity\":1}]}";
        String orderNo = com.jayway.jsonpath.JsonPath.read(
                mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.currency").value("EUR"))
                        .andExpect(jsonPath("$.itemsTotal").value(37.50))
                        .andReturn().getResponse().getContentAsString(), "$.orderNo");

        CustomerOrder order = orders.findAll().stream()
                .filter(o -> orderNo.equals(o.getOrderNo())).findFirst().orElseThrow();
        assertThat(order.getCurrency()).isEqualTo(Currency.EUR);
        // 英文商品名写进订单（欧元订单视为英文前台订单）
        assertThat(order.getItems()).extracting(i -> i.getProductName()).containsExactlyInAnyOrder("Dog Leash", "Cat Teaser");
        assertThat(order.getItems().get(0).getUnitPrice()).isEqualByComparingTo("12.50");
    }
}
