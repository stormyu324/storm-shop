package com.javastorm.shop.repository;

import com.javastorm.shop.domain.TaxRate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TaxRateRepository extends JpaRepository<TaxRate, Long> {

    List<TaxRate> findAllByOrderByCountryAscRegionAsc();

    /** region 为空时查国家级税率。 */
    @Query("select t from TaxRate t where t.country = :country and "
            + "((:region is null and t.region is null) or t.region = :region)")
    Optional<TaxRate> find(@Param("country") String country, @Param("region") String region);

    boolean existsByCountryAndRegionIsNotNullAndEnabledTrue(String country);
}
