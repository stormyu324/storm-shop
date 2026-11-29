package com.javastorm.shop.service;

import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.OrderStatus;
import com.javastorm.shop.repository.OrderRepository;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class AnalyticsService {
    private final OrderRepository orders;

    public AnalyticsService(OrderRepository orders) {
        this.orders = orders;
    }

    public record Daily(LocalDate date, long orders, BigDecimal paid, BigDecimal refunded) {}

    public record TopProduct(Long productId, String title, long quantity) {}

    public record Summary(
            Currency currency,
            long orders,
            long paidOrders,
            BigDecimal paid,
            BigDecimal refunded,
            BigDecimal net,
            BigDecimal averageOrder,
            BigDecimal paymentConversion,
            List<Daily> daily,
            List<TopProduct> topProducts) {}

    static boolean received(CustomerOrder order) {
        return order.getPaidAt() != null;
    }

    /** 收入不含销售税：税是代收代缴的钱，不是商家的收入。 */
    static BigDecimal revenue(CustomerOrder o) {
        return o.getTotal().subtract(o.getTaxAmount());
    }

    /**
     * 实际退款中属于收入的部分：按订单累计已退金额（含多次部分退款）统计，
     * 并按税额占订单总额的比例扣掉退回的税。
     */
    static BigDecimal refundedRevenue(CustomerOrder o) {
        BigDecimal refunded = o.getRefundedAmount();
        // “已退款”就是全额退款（0.1.0 时退的订单没有记录已退金额，V7 迁移已补上；这里再兜底一次）
        if (o.getStatus() == OrderStatus.REFUNDED) {
            refunded = refunded.max(o.getTotal());
        }
        if (refunded.signum() <= 0 || o.getTotal().signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (o.getTaxAmount().signum() <= 0) {
            return refunded;
        }
        return refunded.multiply(revenue(o)).divide(o.getTotal(), 2, RoundingMode.HALF_UP);
    }

    @Cacheable(value = "analytics", key = "#start + ':' + #end")
    @Transactional(readOnly = true)
    public List<Summary> report(LocalDate start, LocalDate end) {
        if (start == null
                || end == null
                || end.isBefore(start)
                || ChronoUnit.DAYS.between(start, end) > 365) {
            throw new BusinessException("日期范围须在 366 天内");
        }
        var all =
                orders.findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(
                        start.atStartOfDay(), end.plusDays(1).atStartOfDay());
        List<Summary> report = new ArrayList<>();
        for (Currency currency : Currency.values()) {
            var list = all.stream().filter(o -> o.getCurrency() == currency).toList();
            var paid = list.stream().filter(AnalyticsService::received).toList();
            BigDecimal gross =
                    paid.stream().map(AnalyticsService::revenue).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal refunded =
                    paid.stream()
                            .map(AnalyticsService::refundedRevenue)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
            List<Daily> daily = new ArrayList<>();
            for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
                LocalDate date = day;
                var rows = list.stream().filter(o -> o.getCreatedAt().toLocalDate().equals(date)).toList();
                var dayPaid = rows.stream().filter(AnalyticsService::received).toList();
                daily.add(
                        new Daily(
                                day,
                                rows.size(),
                                dayPaid.stream()
                                        .map(AnalyticsService::revenue)
                                        .reduce(BigDecimal.ZERO, BigDecimal::add),
                                dayPaid.stream()
                                        .map(AnalyticsService::refundedRevenue)
                                        .reduce(BigDecimal.ZERO, BigDecimal::add)));
            }
            Map<Long, TopProduct> top = new HashMap<>();
            paid.stream()
                    .filter(o -> o.getStatus() != OrderStatus.REFUNDED)
                    .flatMap(o -> o.getItems().stream())
                    .forEach(
                            i -> {
                                var previous = top.get(i.getProductId());
                                top.put(
                                        i.getProductId(),
                                        new TopProduct(
                                                i.getProductId(),
                                                i.getProductName(),
                                                i.getQuantity() + (previous == null ? 0 : previous.quantity())));
                            });
            report.add(
                    new Summary(
                            currency,
                            list.size(),
                            paid.size(),
                            gross,
                            refunded,
                            gross.subtract(refunded),
                            paid.isEmpty()
                                    ? BigDecimal.ZERO
                                    : gross.divide(BigDecimal.valueOf(paid.size()), 2, RoundingMode.HALF_UP),
                            list.isEmpty()
                                    ? BigDecimal.ZERO
                                    : BigDecimal.valueOf(paid.size() * 100L)
                                            .divide(BigDecimal.valueOf(list.size()), 2, RoundingMode.HALF_UP),
                            daily,
                            top.values().stream()
                                    .sorted(Comparator.comparingLong(TopProduct::quantity).reversed())
                                    .limit(10)
                                    .toList()));
        }
        return report;
    }
}
