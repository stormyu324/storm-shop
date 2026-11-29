package com.javastorm.shop.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import java.math.BigDecimal;

/** 销售税税率：按收货国家，可细到州 / 省（region 为空表示整个国家）。 */
@Entity
public class TaxRate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 2)
    private String country;

    @Column(length = 20)
    private String region;

    /** 0.0725 表示 7.25%。 */
    @Column(nullable = false, precision = 6, scale = 4)
    private BigDecimal rate;

    /** 运费是否也要交税（美国多数州运费不计税，部分州计税）。 */
    private boolean includeShipping;

    private boolean enabled = true;

    public Long getId() { return id; }
    public String getCountry() { return country; }
    public void setCountry(String country) { this.country = country; }
    public String getRegion() { return region; }
    public void setRegion(String region) { this.region = region; }
    public BigDecimal getRate() { return rate; }
    public void setRate(BigDecimal rate) { this.rate = rate; }
    public boolean isIncludeShipping() { return includeShipping; }
    public void setIncludeShipping(boolean includeShipping) { this.includeShipping = includeShipping; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
