package com.javastorm.shop.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 店铺主体信息（政策页、联系页用）和广告统计编号。模板里通过 ${@storeInfo} 调用。
 * 没填的联系方式不显示在页面上，启动时在日志里提醒。
 */
@Component("storeInfo")
public class StoreInfo {

    private static final Logger log = LoggerFactory.getLogger(StoreInfo.class);
    /** 欧盟、英国网购的法定最短无理由退货天数。 */
    private static final int EU_WITHDRAWAL_DAYS = 14;
    private static final Pattern GA_ID = Pattern.compile("G-[A-Z0-9]{4,20}");
    private static final Pattern PIXEL_ID = Pattern.compile("\\d{5,20}");

    private final String legalName;
    private final String address;
    private final String email;
    private final String phone;
    private final int returnDays;
    private final String gaMeasurementId;
    private final String metaPixelId;

    public StoreInfo(@Value("${shop.store.legal-name:}") String legalName,
                     @Value("${shop.store.address:}") String address,
                     @Value("${shop.store.email:}") String email,
                     @Value("${shop.store.phone:}") String phone,
                     @Value("${shop.store.return-days:14}") int returnDays,
                     @Value("${shop.analytics.ga-measurement-id:}") String gaMeasurementId,
                     @Value("${shop.analytics.meta-pixel-id:}") String metaPixelId) {
        if (returnDays < 1) {
            throw new IllegalArgumentException("RETURN_DAYS 必须大于 0");
        }
        this.legalName = clean(legalName);
        this.address = clean(address);
        this.email = clean(email);
        this.phone = clean(phone);
        this.returnDays = returnDays;
        this.gaMeasurementId = checked(gaMeasurementId, GA_ID, "GA_MEASUREMENT_ID 格式不正确，应类似 G-XXXXXXXXXX");
        this.metaPixelId = checked(metaPixelId, PIXEL_ID, "META_PIXEL_ID 格式不正确，应为一串数字");
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String checked(String value, Pattern format, String error) {
        String v = clean(value);
        if (v != null && !format.matcher(v).matches()) {
            throw new IllegalArgumentException(error);
        }
        return v;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warnMissing() {
        List<String> missing = new ArrayList<>();
        if (legalName == null) missing.add("STORE_LEGAL_NAME");
        if (address == null) missing.add("STORE_ADDRESS");
        if (email == null) missing.add("STORE_EMAIL");
        if (!missing.isEmpty()) {
            log.warn("政策页和联系页缺少店铺信息，正式营业前请设置：{}", String.join("、", missing));
        }
        if (returnDays < EU_WITHDRAWAL_DAYS) {
            log.warn("RETURN_DAYS={} 少于欧盟和英国法定的 {} 天无理由退货期，卖到这些地区前请调整", returnDays, EU_WITHDRAWAL_DAYS);
        }
    }

    public String getLegalName() {
        return legalName;
    }

    public String getAddress() {
        return address;
    }

    public String getEmail() {
        return email;
    }

    public String getPhone() {
        return phone;
    }

    public int getReturnDays() {
        return returnDays;
    }

    public String getGaMeasurementId() {
        return gaMeasurementId;
    }

    public String getMetaPixelId() {
        return metaPixelId;
    }

    public boolean isAnalyticsEnabled() {
        return gaMeasurementId != null || metaPixelId != null;
    }
}
