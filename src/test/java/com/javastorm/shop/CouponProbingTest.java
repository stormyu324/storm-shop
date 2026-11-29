package com.javastorm.shop;

import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.domain.ProductStatus;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.service.CouponService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 优惠码不能被脚本批量试探：同一 IP 试错 20 次后暂停试算，连正确的优惠码也不返回结果。 */
@SpringBootTest(properties = "shop.demo-data=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CouponProbingTest {

    @Autowired MockMvc mvc;
    @Autowired CouponService coupons;
    @Autowired ProductRepository products;

    private static RequestPostProcessor from(String ip) {
        return r -> {
            r.setRemoteAddr(ip);
            return r;
        };
    }

    private String quote(Long productId, String code) {
        return "{\"currency\":\"CNY\",\"country\":\"CN\",\"couponCode\":\"" + code + "\","
                + "\"items\":[{\"productId\":" + productId + ",\"quantity\":1}]}";
    }

    @Test
    void guessingCouponCodesGetsPausedPerAddress() throws Exception {
        Product p = new Product();
        p.setName("Coupon probe");
        p.setSku("PROBE-" + UUID.randomUUID());
        p.setPrice(new BigDecimal("100.00"));
        p.setStock(5);
        p.setStatus(ProductStatus.ON_SALE);
        p = products.saveAndFlush(p);
        String real = "VIP" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        coupons.save(null, real, "FIXED", new BigDecimal("10"), BigDecimal.ZERO, Currency.CNY,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), true, 100);

        // 正确的优惠码正常试算
        mvc.perform(post("/api/shipping/quote").with(from("198.51.100.7")).contentType(MediaType.APPLICATION_JSON)
                        .content(quote(p.getId(), real)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discountAmount").value(10.00));

        // 同一 IP 连续试错 20 次
        for (int i = 0; i < 20; i++) {
            mvc.perform(post("/api/shipping/quote").with(from("198.51.100.7")).contentType(MediaType.APPLICATION_JSON)
                            .content(quote(p.getId(), "GUESS" + i)))
                    .andExpect(status().isUnprocessableEntity());
        }
        // 之后连正确的也不再返回结果，脚本无法从“成功”里筛出有效优惠码
        mvc.perform(post("/api/shipping/quote").with(from("198.51.100.7")).contentType(MediaType.APPLICATION_JSON)
                        .content(quote(p.getId(), real)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("尝试次数过多")));
        // 不填优惠码的运费试算不受影响；其他顾客不受影响
        mvc.perform(post("/api/shipping/quote").with(from("198.51.100.7")).contentType(MediaType.APPLICATION_JSON)
                        .content(quote(p.getId(), "")))
                .andExpect(status().isOk());
        mvc.perform(post("/api/shipping/quote").with(from("198.51.100.8")).contentType(MediaType.APPLICATION_JSON)
                        .content(quote(p.getId(), real)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.discountAmount").value(10.00));
    }
}
