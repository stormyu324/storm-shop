package com.javastorm.shop.service;

import com.javastorm.shop.domain.TaxRate;
import com.javastorm.shop.repository.TaxRateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 销售税：按收货国家（可细到州 / 省）查后台配置的税率，对优惠后的商品金额（税率设置了“运费计税”时加上运费）计税，
 * 四舍五入到分。没有配置税率的国家不加税（例如国内价格已含增值税）。
 */
@Service
public class TaxService {

    /** 税率上限 50%，防止把 7.25 误填成 725%。 */
    static final BigDecimal MAX_RATE = new BigDecimal("0.5");

    private final TaxRateRepository rates;

    public TaxService(TaxRateRepository rates) {
        this.rates = rates;
    }

    /**
     * @param amount          应税金额（不含运费部分）
     * @param regionRequired  这个国家按州 / 省设了税率，但顾客没填州 / 省
     */
    public record Tax(BigDecimal rate, BigDecimal amount, boolean regionRequired) {
        static final Tax NONE = new Tax(BigDecimal.ZERO, BigDecimal.ZERO, false);
    }

    public static String normalizeRegion(String region) {
        return region == null || region.isBlank() ? null : region.trim().toUpperCase(Locale.ROOT);
    }

    /** 试算（结账页、运费试算接口）：缺州 / 省时不报错，只返回 regionRequired。 */
    @Transactional(readOnly = true)
    public Tax quote(String country, String region, BigDecimal itemsAfterDiscount, BigDecimal shipping) {
        if (country == null || country.isBlank()) {
            return Tax.NONE;
        }
        String c = country.trim().toUpperCase(Locale.ROOT);
        String r = normalizeRegion(region);
        boolean regionRequired = false;
        // 填了一个不存在的州（如 US 的 XX）：当作没填，否则会查不到州税率、少收税
        if (r != null && !Regions.isValid(c, r)) {
            r = null;
            regionRequired = rates.existsByCountryAndRegionIsNotNullAndEnabledTrue(c);
        }
        TaxRate rate = null;
        if (r != null) {
            rate = rates.find(c, r).filter(TaxRate::isEnabled).orElse(null);
        }
        if (rate == null) {
            if (r == null && rates.existsByCountryAndRegionIsNotNullAndEnabledTrue(c)) {
                regionRequired = true;
            }
            rate = rates.find(c, null).filter(TaxRate::isEnabled).orElse(null);
        }
        if (rate == null) {
            return new Tax(BigDecimal.ZERO, BigDecimal.ZERO, regionRequired);
        }
        BigDecimal base = itemsAfterDiscount.max(BigDecimal.ZERO);
        if (rate.isIncludeShipping() && shipping != null) {
            base = base.add(shipping);
        }
        return new Tax(rate.getRate(), base.multiply(rate.getRate()).setScale(2, RoundingMode.HALF_UP), regionRequired);
    }

    /** 下单时计税：按州 / 省收税的国家必须填州 / 省。 */
    @Transactional(readOnly = true)
    public Tax forOrder(String country, String region, BigDecimal itemsAfterDiscount, BigDecimal shipping) {
        Tax tax = quote(country, region, itemsAfterDiscount, shipping);
        if (tax.regionRequired()) {
            throw new BusinessException("error.tax.regionRequired", "请填写收货地址所在州 / 省的正确代码（如 CA）");
        }
        return tax;
    }

    // ---------- 后台维护 ----------

    @Transactional(readOnly = true)
    public List<TaxRate> list() {
        return rates.findAllByOrderByCountryAscRegionAsc();
    }

    @Transactional
    public TaxRate save(Long id, String country, String region, BigDecimal rate, boolean includeShipping, boolean enabled) {
        String c = country == null ? "" : country.trim().toUpperCase(Locale.ROOT);
        if (!Countries.isValid(c)) {
            throw new BusinessException("国家代码无效（两位字母，如 US）");
        }
        String r = normalizeRegion(region);
        if (r != null && !r.matches("[A-Z0-9-]{1,20}")) {
            throw new BusinessException("州 / 省代码只能是字母、数字和横线，最多 20 位（如 CA）");
        }
        if (r != null && !Regions.isValid(c, r)) {
            throw new BusinessException("「" + r + "」不是 " + c + " 的州 / 省代码");
        }
        if (rate == null || rate.signum() < 0 || rate.compareTo(MAX_RATE) > 0 || rate.scale() > 4) {
            throw new BusinessException("税率必须在 0 到 0.5 之间（7.25% 填 0.0725），最多 4 位小数");
        }
        TaxRate t = id == null ? new TaxRate() : rates.findById(id).orElseThrow(() -> new BusinessException("税率不存在"));
        rates.find(c, r).filter(other -> !Objects.equals(other.getId(), t.getId())).ifPresent(other -> {
            throw new BusinessException("这个国家 / 州已经设置过税率");
        });
        t.setCountry(c);
        t.setRegion(r);
        t.setRate(rate);
        t.setIncludeShipping(includeShipping);
        t.setEnabled(enabled);
        return rates.save(t);
    }

    @Transactional
    public void delete(Long id) {
        rates.deleteById(id);
    }
}
