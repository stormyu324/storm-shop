package com.javastorm.shop;

import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.MemberAccount;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.domain.ProductStatus;
import com.javastorm.shop.repository.MemberRepository;
import com.javastorm.shop.repository.OrderRepository;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.service.StoreInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 面向海外上线的基础：默认英文、城市和邮编、政策页、经同意才启用的广告统计。 */
@SpringBootTest(properties = {"shop.demo-data=false", "shop.default-lang=en",
        "shop.store.legal-name=Example Pets Ltd", "shop.store.address=1 Example Road", "shop.store.email=help@example.invalid",
        "shop.store.return-days=30",
        "shop.analytics.ga-measurement-id=G-TEST12345", "shop.analytics.meta-pixel-id=1234567890"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OverseasLaunchTest {

    @Autowired MockMvc mvc;
    @Autowired ProductRepository products;
    @Autowired OrderRepository orders;
    @Autowired MemberRepository members;

    private Product leash;

    @BeforeEach
    void setUp() {
        leash = new Product();
        leash.setName("牵引绳");
        leash.setTitleEn("Dog Leash");
        leash.setSku("LAUNCH-" + UUID.randomUUID());
        leash.setPrice(new BigDecimal("71.00"));
        leash.setPriceUsd(new BigDecimal("9.99"));
        leash.setStock(50);
        leash.setStatus(ProductStatus.ON_SALE);
        leash = products.saveAndFlush(leash);
    }

    private MockHttpSession cart() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/cart/add").session(session).with(csrf()).param("productId", leash.getId().toString()));
        return session;
    }

    private ResultActions checkout(String country, String city, String postalCode) throws Exception {
        return mvc.perform(post("/checkout").session(cart()).with(csrf())
                .param("customerName", "John").param("email", "buyer@example.invalid").param("phone", "+1 415 555 0100").param("address", "1 Market St")
                .param("country", country).param("city", city).param("postalCode", postalCode));
    }

    @Test
    void firstVisitIsEnglishAndAdminMessagesStayChinese() throws Exception {
        mvc.perform(get("/products/" + leash.getId()))
                .andExpect(content().string(allOf(containsString("Dog Leash"), containsString("$9.99"),
                        containsString("lang=\"en\""))));
        mvc.perform(get("/api/admin/orders")).andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("请先登录后台")));
    }

    @Test
    void checkoutRequiresCityAndValidPostalCode() throws Exception {
        long before = orders.count();
        checkout("US", "", "").andExpect(status().isOk())
                .andExpect(content().string(not(containsString("优惠"))))
                .andExpect(content().string(allOf(containsString("Please enter your city"),
                        containsString("Please enter your ZIP / postal code"))));
        checkout("US", "San Francisco", "ABC").andExpect(content().string(
                containsString("Please enter a valid ZIP / postal code for United States")));
        assertThat(orders.count()).isEqualTo(before);

        checkout("GB", " London ", "sw1a 1aa").andExpect(redirectedUrl("/order-success"));
        CustomerOrder order = orders.findAll().stream()
                .filter(o -> "SW1A 1AA".equals(o.getShipPostalCode())).findFirst().orElseThrow();
        assertThat(order.getShipCity()).isEqualTo("London");
        assertThat(order.getAddress()).isEqualTo("1 Market St");

        // 没有邮编的地区不强制
        checkout("HK", "", "").andExpect(redirectedUrl("/order-success"));
    }

    @Test
    void checkoutRequiresEmail() throws Exception {
        long before = orders.count();
        mvc.perform(post("/checkout").session(cart()).with(csrf())
                        .param("customerName", "John").param("phone", "+1 415 555 0100").param("address", "1 Market St")
                        .param("country", "US").param("city", "Austin").param("postalCode", "78701").param("email", " "))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Please enter your email")));
        assertThat(orders.count()).isEqualTo(before);
    }

    @Test
    void memberCheckoutUsesMemberEmail() throws Exception {
        String email = "member-" + UUID.randomUUID() + "@example.invalid";
        MemberAccount member = new MemberAccount();
        member.setEmail(email);
        member = members.saveAndFlush(member);
        MockHttpSession session = cart();
        session.setAttribute("memberId", member.getId());
        session.setAttribute("memberExpiry", Instant.now().plusSeconds(3600));

        mvc.perform(get("/checkout").session(session)).andExpect(content().string(containsString(email)));
        mvc.perform(post("/checkout").session(session).with(csrf())
                        .param("customerName", "John").param("phone", "+1 415 555 0100").param("address", "1 Market St")
                        .param("country", "US").param("city", "Austin").param("postalCode", "78701"))
                .andExpect(redirectedUrl("/order-success"));
        assertThat(orders.findAll()).anyMatch(o -> email.equals(o.getEmail()));
    }

    @Test
    void apiAcceptsCityAndRejectsBadPostalCode() throws Exception {
        String body = """
                {"currency":"USD","customerName":"John","phone":"+1 415 555 0100","address":"1 Market St","country":"US",
                 "city":"Austin","postalCode":"%s","items":[{"productId":%d,"quantity":1}]}""";
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body.formatted("7870", leash.getId())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.postalCode").exists());
        mvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body.formatted("78701", leash.getId())))
                .andExpect(status().isCreated());
        assertThat(orders.findAll()).anyMatch(o -> "Austin".equals(o.getShipCity()) && "78701".equals(o.getShipPostalCode()));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void orderExportHasCityAndPostalCode() throws Exception {
        checkout("US", "Seattle", "98101").andExpect(redirectedUrl("/order-success"));
        String csv = mvc.perform(get("/api/admin/orders/fulfillment/export")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains("城市", "邮编", "Seattle", "98101");
    }

    @Test
    void policyPagesInBothLanguages() throws Exception {
        for (String page : new String[]{"shipping", "returns", "privacy", "terms", "contact"}) {
            mvc.perform(get("/pages/" + page)).andExpect(status().isOk())
                    .andExpect(content().string(allOf(containsString("Example Pets Ltd"), containsString("help@example.invalid"),
                            containsString("lang=\"en\""), not(containsString("??")))));
            mvc.perform(get("/pages/" + page).param("lang", "zh")).andExpect(status().isOk())
                    .andExpect(content().string(allOf(containsString("商家信息"), not(containsString("??")))));
        }
        mvc.perform(get("/pages/returns")).andExpect(content().string(containsString("30-day returns")));
        mvc.perform(get("/pages/privacy")).andExpect(content().string(
                allOf(containsString("Google Analytics"), containsString("Meta (Facebook"))));
        mvc.perform(get("/pages/unknown")).andExpect(status().isNotFound());
        mvc.perform(get("/")).andExpect(content().string(containsString("/pages/privacy")));
    }

    @Test
    void trackingWaitsForConsentAndAdminPolicyStaysStrict() throws Exception {
        // 页面里只有本站脚本和默认隐藏的同意提示，第三方脚本由 analytics.js 在顾客同意后加载
        mvc.perform(get("/products/" + leash.getId()))
                .andExpect(content().string(allOf(containsString("id=\"cookie-banner\""), containsString("data-track=\"view_item\""),
                        containsString("data-value=\"9.99\""), containsString("data-currency=\"USD\""),
                        not(containsString("googletagmanager.com")), not(containsString("connect.facebook.net")))))
                .andExpect(header().string("Content-Security-Policy", allOf(
                        containsString("script-src 'self' https://www.googletagmanager.com https://connect.facebook.net;"),
                        containsString("https://*.google-analytics.com"))));
        for (String path : new String[]{"/admin/", "/api/products"}) {
            mvc.perform(get(path)).andExpect(header().string("Content-Security-Policy", not(containsString("googletagmanager"))));
        }
    }

    @Test
    void rejectsMalformedTrackingIds() {
        assertThatThrownBy(() -> new StoreInfo("", "", "", "", 14, "UA-1; script-src *", ""))
                .hasMessageContaining("GA_MEASUREMENT_ID");
        assertThatThrownBy(() -> new StoreInfo("", "", "", "", 14, "", "abc")).hasMessageContaining("META_PIXEL_ID");
        assertThat(new StoreInfo("", "", "", "", 14, "", "").isAnalyticsEnabled()).isFalse();
    }
}
