package com.javastorm.shop.service;

import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.InvoiceRequest;
import com.javastorm.shop.domain.OrderStatus;
import com.javastorm.shop.repository.InvoiceRequestRepository;
import com.javastorm.shop.repository.OrderRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/**
 * 发票：顾客在订单查询页申请（个人 / 企业抬头、税号），商家在税务系统开好后上传 PDF，顾客收到邮件后在订单查询页下载。
 * 不对接开票平台，开票动作由商家在税务系统完成；以后要自动开票，在 {@link #issue} 这一步接入即可。
 */
@Service
public class InvoiceService {

    static final int MAX_PDF_BYTES = 10 * 1024 * 1024;
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private final InvoiceRequestRepository invoices;
    private final OrderRepository orders;
    private final OrderMailService mail;

    public InvoiceService(InvoiceRequestRepository invoices, OrderRepository orders, OrderMailService mail) {
        this.invoices = invoices;
        this.orders = orders;
        this.mail = mail;
    }

    public record InvoiceView(Long id, Long orderId, String orderNo, String titleType, String title, String taxNo,
                              String email, String state, String note, String fileName,
                              LocalDateTime createdAt, LocalDateTime issuedAt) {
    }

    private InvoiceView view(InvoiceRequest r) {
        String orderNo = orders.findById(r.getOrderId()).map(CustomerOrder::getOrderNo).orElse(null);
        return new InvoiceView(r.getId(), r.getOrderId(), orderNo, r.getTitleType(), r.getTitle(), r.getTaxNo(),
                r.getEmail(), r.getState(), r.getNote(), r.getFileName(), r.getCreatedAt(), r.getIssuedAt());
    }

    @Transactional(readOnly = true)
    public Optional<InvoiceView> forOrder(Long orderId) {
        return invoices.findByOrderId(orderId).map(this::view);
    }

    /** 顾客申请或修改（被退回后可以改了再提交；已开具的不能改）。 */
    @Transactional
    public InvoiceView request(Long orderId, String titleType, String title, String taxNo, String email) {
        CustomerOrder order = orders.findForUpdate(orderId).orElseThrow(() -> new BusinessException("订单不存在"));
        if (order.getPaidAt() == null || Set.of(OrderStatus.CANCELLED, OrderStatus.REFUNDED).contains(order.getStatus())) {
            throw new BusinessException("订单付款后才能申请发票；已取消或已全额退款的订单不能开票");
        }
        if (!Set.of("PERSONAL", "COMPANY").contains(titleType)) {
            throw new BusinessException("请选择个人或企业抬头");
        }
        String no = taxNo == null || taxNo.isBlank() ? null : taxNo.trim().toUpperCase(java.util.Locale.ROOT);
        if ("COMPANY".equals(titleType) && (no == null || !no.matches("[0-9A-Z]{15,20}"))) {
            throw new BusinessException("企业抬头请填写纳税人识别号（统一社会信用代码，15–20 位数字或大写字母）");
        }
        InvoiceRequest r = invoices.findByOrderId(orderId).orElseGet(InvoiceRequest::new);
        if ("ISSUED".equals(r.getState()) && r.getId() != null) {
            throw new BusinessException("发票已经开具，如需重开请联系客服");
        }
        r.setOrderId(orderId);
        r.setTitleType(titleType);
        r.setTitle(title.trim());
        r.setTaxNo("COMPANY".equals(titleType) ? no : null);
        r.setEmail(email.trim());
        r.setState("REQUESTED");
        r.setNote(null);
        r.setUpdatedAt(LocalDateTime.now());
        return view(invoices.save(r));
    }

    @Transactional(readOnly = true)
    public Page<InvoiceView> list(String state, int page) {
        PageRequest p = PageRequest.of(Math.max(0, page), 20);
        Page<InvoiceRequest> result = state == null || state.isBlank()
                ? invoices.findAllByOrderByIdDesc(p) : invoices.findByStateOrderByIdAsc(state, p);
        return result.map(this::view);
    }

    /** 商家上传开好的发票 PDF，通知顾客下载。 */
    @Transactional
    public InvoiceView issue(Long id, String fileName, byte[] pdf) {
        InvoiceRequest r = invoices.findById(id).orElseThrow(() -> new BusinessException("发票申请不存在"));
        CustomerOrder order = orders.findForUpdate(r.getOrderId())
                .orElseThrow(() -> new BusinessException("订单不存在"));
        if (order.getPaidAt() == null || Set.of(OrderStatus.CANCELLED, OrderStatus.REFUNDED).contains(order.getStatus())) {
            throw new BusinessException("订单未付款、已取消或已全额退款，不能开具发票");
        }
        if (pdf == null || pdf.length == 0 || pdf.length > MAX_PDF_BYTES
                || pdf.length < PDF_MAGIC.length || !Arrays.equals(Arrays.copyOf(pdf, PDF_MAGIC.length), PDF_MAGIC)) {
            throw new BusinessException("请上传 10MB 以内的 PDF 发票文件");
        }
        r.setFileName(fileName == null || fileName.isBlank() ? "invoice.pdf" : fileName.replaceAll("[\\\\/\"\\r\\n]", "_"));
        r.setFileData(pdf);
        r.setState("ISSUED");
        r.setNote(null);
        r.setIssuedAt(LocalDateTime.now());
        r.setUpdatedAt(LocalDateTime.now());
        mail.enqueue("INVOICE_ISSUED:" + r.getId() + ":" + r.getIssuedAt(), r.getEmail(),
                "Storm 订单 " + order.getOrderNo() + " 发票已开具 / Invoice issued",
                "订单 " + order.getOrderNo() + " 的发票已开具（抬头：" + r.getTitle() + "）。\n"
                        + "请在商城的「订单查询」页验证邮箱后下载。\nYour invoice is ready. Download it from the order lookup page.",
                LocalDateTime.now().plusDays(7));
        return view(r);
    }

    /** 退回申请（如抬头或税号有误），顾客可以修改后重新提交。 */
    @Transactional
    public InvoiceView reject(Long id, String note) {
        if (note == null || note.isBlank()) {
            throw new BusinessException("请填写退回原因，顾客会看到");
        }
        InvoiceRequest r = invoices.findById(id).orElseThrow(() -> new BusinessException("发票申请不存在"));
        if (!"REQUESTED".equals(r.getState())) {
            throw new BusinessException("只有待开具的申请可以退回");
        }
        r.setState("REJECTED");
        r.setNote(note.trim());
        r.setUpdatedAt(LocalDateTime.now());
        CustomerOrder order = orders.findById(r.getOrderId()).orElseThrow();
        mail.enqueue("INVOICE_REJECTED:" + r.getId() + ":" + r.getUpdatedAt(), r.getEmail(),
                "Storm 订单 " + order.getOrderNo() + " 发票申请需要修改 / Invoice request needs changes",
                "原因：" + note.trim() + "\n请在「订单查询」页修改后重新提交。", LocalDateTime.now().plusDays(7));
        return view(r);
    }

    public record InvoiceFile(String fileName, byte[] data) {
    }

    @Transactional(readOnly = true)
    public InvoiceFile file(Long id) {
        InvoiceRequest r = invoices.findById(id).filter(x -> "ISSUED".equals(x.getState()))
                .orElseThrow(() -> new BusinessException("发票还没有开具"));
        return new InvoiceFile(r.getFileName(), r.getFileData());
    }

    @Transactional(readOnly = true)
    public InvoiceFile fileForOrder(Long orderId) {
        InvoiceRequest r = invoices.findByOrderId(orderId).filter(x -> "ISSUED".equals(x.getState()))
                .orElseThrow(() -> new BusinessException("发票还没有开具"));
        return new InvoiceFile(r.getFileName(), r.getFileData());
    }
}
