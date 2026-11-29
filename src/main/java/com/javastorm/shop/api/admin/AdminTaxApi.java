package com.javastorm.shop.api.admin;

import com.javastorm.shop.domain.TaxRate;
import com.javastorm.shop.service.TaxService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/** 后台销售税税率表（仅管理员）。 */
@RestController
@RequestMapping("/api/admin/tax-rates")
public class AdminTaxApi {

    private final TaxService taxes;

    public AdminTaxApi(TaxService taxes) {
        this.taxes = taxes;
    }

    /** @param rate 0.0725 表示 7.25%；region 为空表示整个国家 */
    public record TaxRateRequest(@NotBlank @Size(max = 2) String country, @Size(max = 20) String region,
                                 @NotNull BigDecimal rate, boolean includeShipping, boolean enabled) {}

    @GetMapping
    public List<TaxRate> list() {
        return taxes.list();
    }

    @PostMapping
    public TaxRate create(@Valid @RequestBody TaxRateRequest req) {
        return taxes.save(null, req.country(), req.region(), req.rate(), req.includeShipping(), req.enabled());
    }

    @PutMapping("/{id}")
    public TaxRate update(@PathVariable Long id, @Valid @RequestBody TaxRateRequest req) {
        return taxes.save(id, req.country(), req.region(), req.rate(), req.includeShipping(), req.enabled());
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        taxes.delete(id);
    }
}
