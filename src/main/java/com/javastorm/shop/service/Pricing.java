package com.javastorm.shop.service;

import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.Product;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * 计算商品在不同币种下的价格。美元 / 欧元价格优先用商品上填写的“美元售价”“欧元售价”，
 * 没填时按 shop.cny-per-usd / shop.cny-per-eur 汇率从人民币换算。模板里通过 ${@pricing} 调用。
 */
@Component("pricing")
public class Pricing {

    private final BigDecimal cnyPerUsd;
    private final BigDecimal cnyPerEur;

    public Pricing(@Value("${shop.cny-per-usd}") BigDecimal cnyPerUsd,
                   @Value("${shop.cny-per-eur:7.80}") BigDecimal cnyPerEur) {
        if (cnyPerUsd.signum() <= 0) {
            throw new IllegalArgumentException("shop.cny-per-usd 必须大于 0");
        }
        if (cnyPerEur.signum() <= 0) {
            throw new IllegalArgumentException("shop.cny-per-eur 必须大于 0");
        }
        this.cnyPerUsd = cnyPerUsd;
        this.cnyPerEur = cnyPerEur;
    }

    /** 商品上单独填写的外币售价，没填返回 null。 */
    private static BigDecimal fixedPrice(Product p, Currency currency) {
        return switch (currency) {
            case CNY -> p.getPrice();
            case USD -> p.getPriceUsd();
            case EUR -> p.getPriceEur();
        };
    }

    public BigDecimal price(Product p, Currency currency) {
        BigDecimal fixed = fixedPrice(p, currency);
        return fixed != null ? fixed : convert(p.getPrice(), currency);
    }

    /** 划线价：外币按与售价相同的比例换算，保证折扣幅度一致。 */
    public BigDecimal originalPrice(Product p, Currency currency) {
        if (!p.hasDiscount()) {
            return null;
        }
        if (currency == Currency.CNY) {
            return p.getOriginalPrice();
        }
        BigDecimal fixed = fixedPrice(p, currency);
        if (fixed == null || p.getPrice().signum() == 0) {
            return convert(p.getOriginalPrice(), currency);
        }
        return p.getOriginalPrice().multiply(fixed)
                .divide(p.getPrice(), 2, RoundingMode.HALF_UP);
    }

    public BigDecimal toUsd(BigDecimal cny) {
        return convert(cny, Currency.USD);
    }

    /** 人民币金额按汇率换算成指定币种。 */
    public BigDecimal convert(BigDecimal cny, Currency currency) {
        BigDecimal converted = switch (currency) {
            case CNY -> cny;
            case USD -> cny.divide(cnyPerUsd, 2, RoundingMode.HALF_UP);
            case EUR -> cny.divide(cnyPerEur, 2, RoundingMode.HALF_UP);
        };
        // 很便宜的商品换算后可能四舍五入成 0：不能变成免费（整单 0 元会被直接当成已付款），最少按 0.01 计
        if (cny.signum() > 0 && converted.signum() == 0) {
            return new BigDecimal("0.01");
        }
        return converted;
    }

    public String format(BigDecimal amount, Currency currency) {
        if (amount == null) {
            return "";
        }
        DecimalFormat f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return currency.getSymbol() + f.format(amount);
    }

    public String formatPrice(Product p, Currency currency) {
        return format(price(p, currency), currency);
    }

    public String formatOriginalPrice(Product p, Currency currency) {
        return format(originalPrice(p, currency), currency);
    }
}
