package com.javastorm.shop.api;

import com.javastorm.shop.domain.Currency;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/** 公开接口（商城前台）的数据格式。 */
public final class StoreDtos {

    private StoreDtos() {
    }

    public record CategoryDto(Long id, String name) {
    }

    public record CountryDto(String code, String name) {
    }

    @Schema(description = "商品列表里的一项；同一款号的多个规格只显示一个")
    public record ProductSummary(
            Long id, String sku, String title, String mainImage,
            BigDecimal price, BigDecimal originalPrice, Currency currency,
            @Schema(description = "同款有多个规格且价格不同时为 true，price 是最低价（显示为“xx 起”）") boolean priceFrom,
            @Schema(description = "同款规格数，没有款号时为 1") int variantCount,
            boolean inStock, Long categoryId) {
    }

    public record VariantOption(String label, Long productId, boolean selected, boolean available) {
    }

    public record ProductDetail(
            Long id, String sku, String title, String description, List<String> bulletPoints,
            List<String> images, BigDecimal price, BigDecimal originalPrice, Currency currency,
            int stock, String brand, String color, String size, String material,
            CategoryDto category,
            @Schema(description = "可选颜色，点选后跳到对应规格（productId）") List<VariantOption> colors,
            @Schema(description = "可选尺码") List<VariantOption> sizes) {
    }

    public record CartItem(@NotNull Long productId, @Min(1) @Max(99) int quantity) {
    }

    public record QuoteRequest(
            @Schema(description = "不传时按语言和顾客选择：中文 CNY，英文 USD 或 EUR") Currency currency,
            @Schema(description = "寄往国家，ISO 两位代码，如 US", example = "US") String country,
            @NotEmpty @Size(max = 50) List<@Valid CartItem> items, @Size(max = 40) String couponCode,
            @Schema(description = "收货州 / 省代码（美国等按州收税时需要），如 CA") @Size(max = 20) String region) {
    }

    public record QuoteLine(Long productId, String title, int quantity, BigDecimal unitPrice, BigDecimal subtotal,
                            boolean available) {
    }

    public record Quote(List<QuoteLine> lines, BigDecimal subtotal, BigDecimal shipping, BigDecimal total,
                        Currency currency, String country,
                        @Schema(description = "false 表示不配送到这个国家") boolean deliverable,
                        @Schema(description = "还差多少可以包邮，没有包邮门槛或已包邮时为 null") BigDecimal freeShippingRemaining,
                        BigDecimal discountAmount,
                        @Schema(description = "销售税（已计入 total）") BigDecimal taxAmount,
                        @Schema(description = "这个国家按州收税但没有传 region，下单时必须补上") boolean regionRequired) {
    }

    public record OrderRequest(
            Currency currency,
            @NotNull String customerName, @NotNull String phone, @NotNull String address, String note,
            @NotNull @Schema(example = "US") String country,
            @NotEmpty @Size(max = 50) List<@Valid CartItem> items,
            @Schema(description = "选填，强烈建议填写：没有邮箱的订单，顾客无法自己查询物流和申请售后") @Email @Size(max = 254) String email,
            @Size(max = 40) String couponCode,
            @Schema(description = "收货州 / 省代码（美国等按州收税时必填），如 CA") @Size(max = 20) String region,
            @Schema(description = "收货城市；选填，建议填写（不填时请写在 address 里）") @Size(max = 100) String city,
            @Schema(description = "邮编；选填，填了会核对格式", example = "94105") @Size(max = 20) String postalCode) {
    }

    public record OrderCreated(
            String orderNo, String status, Currency currency,
            BigDecimal itemsTotal, BigDecimal shippingFee, BigDecimal total,
            @Schema(description = "在线支付时跳转到这个 Stripe 付款页；线下确认的订单为 null") String paymentUrl,
            BigDecimal discountAmount, String couponCode) {
    }
}
