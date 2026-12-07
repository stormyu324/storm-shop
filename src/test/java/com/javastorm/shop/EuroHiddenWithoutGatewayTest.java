package com.javastorm.shop;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

/** 在线支付只接受美元时，页头不提供欧元切换（否则欧元订单只能线下收款）。 */
@SpringBootTest(properties = {"shop.demo-data=false",
        "shop.stripe.secret-key=sk_test_dummy", "shop.stripe.currencies=USD", "shop.paypal.currencies=USD"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EuroHiddenWithoutGatewayTest {

    @Autowired MockMvc mvc;

    @Test
    void noEuroSwitchWhenNoGatewayAcceptsEuros() throws Exception {
        mvc.perform(get("/").param("lang", "en"))
                .andExpect(content().string(containsString("lang-switch")))
                .andExpect(content().string(not(containsString("?cur=EUR"))));
    }
}
