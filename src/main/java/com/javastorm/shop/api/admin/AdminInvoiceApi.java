package com.javastorm.shop.api.admin;

import com.javastorm.shop.api.CustomerOrderApi;
import com.javastorm.shop.api.PageDto;
import com.javastorm.shop.service.InvoiceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

/** 后台发票：查看申请、上传开好的 PDF、退回有误的申请。客服和管理员可用。 */
@RestController
@RequestMapping("/api/admin/invoices")
public class AdminInvoiceApi {

    private final InvoiceService invoices;

    public AdminInvoiceApi(InvoiceService invoices) {
        this.invoices = invoices;
    }

    /** @param state REQUESTED 待开具 / ISSUED 已开具 / REJECTED 已退回；不传为全部 */
    @GetMapping
    public PageDto<InvoiceService.InvoiceView> list(@RequestParam(required = false) String state,
                                                    @RequestParam(defaultValue = "0") int page) {
        return PageDto.of(invoices.list(state, page), v -> v);
    }

    @PostMapping("/{id}/file")
    public InvoiceService.InvoiceView upload(@PathVariable Long id, @RequestPart("file") MultipartFile file) throws IOException {
        return invoices.issue(id, file.getOriginalFilename(), file.getBytes());
    }

    public record Rejection(@NotBlank @Size(max = 500) String note) {}

    @PostMapping("/{id}/reject")
    public InvoiceService.InvoiceView reject(@PathVariable Long id, @Valid @RequestBody Rejection req) {
        return invoices.reject(id, req.note());
    }

    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable Long id) {
        return CustomerOrderApi.pdf(invoices.file(id));
    }
}
