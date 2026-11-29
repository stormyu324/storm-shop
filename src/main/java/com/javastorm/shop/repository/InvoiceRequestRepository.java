package com.javastorm.shop.repository;

import com.javastorm.shop.domain.InvoiceRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface InvoiceRequestRepository extends JpaRepository<InvoiceRequest, Long> {

    Optional<InvoiceRequest> findByOrderId(Long orderId);

    Page<InvoiceRequest> findByStateOrderByIdAsc(String state, Pageable pageable);

    Page<InvoiceRequest> findAllByOrderByIdDesc(Pageable pageable);
}
