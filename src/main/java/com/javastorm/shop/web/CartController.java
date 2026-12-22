package com.javastorm.shop.web;

import jakarta.servlet.http.HttpServletRequest;
import com.javastorm.shop.service.CouponProbeGuard;
import com.javastorm.shop.service.TaxService;
import com.javastorm.shop.config.LocaleConfig;
import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.domain.CustomerOrder;
import com.javastorm.shop.domain.OrderStatus;
import com.javastorm.shop.domain.Product;
import com.javastorm.shop.payment.PaymentFlow;
import com.javastorm.shop.payment.PaymentGatewayRegistry;
import com.javastorm.shop.repository.ProductRepository;
import com.javastorm.shop.service.BusinessException;
import com.javastorm.shop.service.Cart;
import com.javastorm.shop.service.CartView;
import com.javastorm.shop.service.Countries;
import com.javastorm.shop.service.CouponService;
import com.javastorm.shop.service.MemberService;
import com.javastorm.shop.service.OrderPlacer;
import com.javastorm.shop.service.OrderService;
import com.javastorm.shop.service.PostalAddresses;
import com.javastorm.shop.service.Pricing;
import com.javastorm.shop.service.SiteUrls;
import com.javastorm.shop.web.form.CheckoutForm;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Controller
public class CartController {

    static final String SHIP_COUNTRY = "shipCountry";

    private final Cart cart;
    private final OrderService orderService;
    private final ProductRepository products;
    private final MessageSource messages;
    private final GlobalModelAdvice advice;
    private final PaymentGatewayRegistry gateways;
    private final PaymentFlow paymentFlow;
    private final SiteUrls siteUrls;
    private final OrderPlacer orderPlacer;
    private final HttpSession session;
    private final Pricing pricing;
    private final CouponService coupons;
    private final TaxService taxes;
    private final CouponProbeGuard couponGuard;
    private final MemberService members;

    public CartController(Cart cart, OrderService orderService, ProductRepository products,
                          MessageSource messages, GlobalModelAdvice advice, PaymentGatewayRegistry gateways,
                          PaymentFlow paymentFlow, SiteUrls siteUrls, OrderPlacer orderPlacer,
                          HttpSession session, Pricing pricing, CouponService coupons, MemberService members,
                          TaxService taxes, CouponProbeGuard couponGuard) {
        this.couponGuard = couponGuard;
        this.taxes = taxes;
        this.coupons = coupons;
        this.members = members;
        this.siteUrls = siteUrls;
        this.orderPlacer = orderPlacer;
        this.session = session;
        this.pricing = pricing;
        this.cart = cart;
        this.orderService = orderService;
        this.products = products;
        this.messages = messages;
        this.advice = advice;
        this.gateways = gateways;
        this.paymentFlow = paymentFlow;
    }

    @GetMapping("/cart")
    public String cart(Model model) {
        model.addAttribute("cart", view());
        return "store/cart";
    }

    @PostMapping("/cart/add")
    public String add(@RequestParam Long productId, @RequestParam(defaultValue = "1") int quantity,
                      @RequestParam(required = false) String buyNow, RedirectAttributes flash) {
        Product p = products.findById(productId).filter(Product::isOnSale)
                .orElseThrow(() -> new BusinessException("error.product.notFound", "商品不存在或已下架"));
        String title = p.title(LocaleConfig.isEnglish());
        if (p.getStock() <= 0) {
            throw new BusinessException("error.product.soldOut", "「" + p.getName() + "」已售罄", title);
        }
        cart.add(productId, Math.max(quantity, 1));
        if (buyNow != null) {
            return "redirect:/checkout";
        }
        flash.addFlashAttribute("message", messages.getMessage("cart.added", new Object[]{title},
                LocaleContextHolder.getLocale()));
        return "redirect:/products/" + productId;
    }

    @PostMapping("/cart/update")
    public String update(@RequestParam Long productId, @RequestParam int quantity) {
        cart.set(productId, quantity);
        return "redirect:/cart";
    }

    @PostMapping("/cart/remove")
    public String remove(@RequestParam Long productId) {
        cart.remove(productId);
        return "redirect:/cart";
    }

    @GetMapping("/checkout")
    public String checkout(Model model) {
        CartView view = view();
        if (view.isEmpty()) {
            return "redirect:/cart";
        }
        CheckoutForm form = new CheckoutForm();
        form.setCountry(shipCountry());
        var member = members.current(session);
        if (member != null) {
            form.setEmail(member.getEmail());
        }
        model.addAttribute("cart", view);
        model.addAttribute("tax", taxes.quote(view.country(), null, view.subtotal(), view.shipping()));
        model.addAttribute("form", form);
        model.addAttribute("countries", Countries.list(LocaleContextHolder.getLocale()));
        return "store/checkout";
    }

    /** 结账页切换国家时重新计算运费（页面上用 JavaScript 调用）。 */
    @GetMapping("/checkout/shipping")
    @ResponseBody
    public Map<String, Object> shippingFor(@RequestParam String country, @RequestParam(required = false) String couponCode,
                                           @RequestParam(required = false) String region,
                                           HttpServletRequest http) {
        if (Countries.isValid(country)) {
            session.setAttribute(SHIP_COUNTRY, country.toUpperCase(Locale.ROOT));
        }
        CartView view = view();
        Locale locale = LocaleContextHolder.getLocale();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deliverable", view.deliverable());
        body.put("shipping", !view.deliverable() ? "—" : view.shipping().signum() == 0
                ? messages.getMessage("cart.shippingFree", null, locale)
                : pricing.format(view.shipping(), view.currency()));
        // 优惠码无效时不影响运费和合计的显示，只在优惠码旁边提示原因（这是 JSON 接口，不能抛出走错误页）
        BigDecimal discount = BigDecimal.ZERO;
        try {
            discount = couponGuard.preview(couponCode, http.getRemoteAddr(),
                    () -> coupons.preview(couponCode, view.subtotal(), view.currency()));
        } catch (BusinessException e) {
            body.put("couponError", e.getMessage());
        }
        body.put("discount", discount.signum() > 0 ? pricing.format(discount, view.currency()) : null);
        TaxService.Tax tax = taxes.quote(view.country(), region, view.subtotal().subtract(discount), view.shipping());
        body.put("tax", tax.amount().signum() > 0 ? pricing.format(tax.amount(), view.currency()) : null);
        body.put("regionRequired", tax.regionRequired());
        body.put("total", pricing.format(view.total().subtract(discount).add(tax.amount()), view.currency()));
        body.put("freeHint", view.freeRemaining() == null ? null
                : messages.getMessage("cart.freeShippingHint",
                new Object[]{pricing.format(view.freeRemaining(), view.currency())}, locale));
        body.put("notice", view.deliverable() ? null
                : messages.getMessage("error.shipping.unavailable",
                new Object[]{Countries.name(view.country(), locale)}, locale));
        return body;
    }

    /** 线下收款订单提交后的成功页；订单只通过 flash 传过来，直接打开或刷新时回到首页，不能凭订单号看别人的信息。 */
    @GetMapping("/order-success")
    public String orderPlaced(Model model) {
        if (!model.containsAttribute("order")) {
            return "redirect:/";
        }
        return "store/order-success";
    }

    @PostMapping("/checkout")
    public String placeOrder(@Valid @ModelAttribute("form") CheckoutForm form, BindingResult binding, Model model,
                             RedirectAttributes flash, HttpSession httpSession) {
        if (!binding.hasFieldErrors("country") && Countries.isValid(form.getCountry())) {
            httpSession.setAttribute(SHIP_COUNTRY, form.getCountry());
        } else if (!binding.hasFieldErrors("country")) {
            binding.rejectValue("country", "invalid",
                    messages.getMessage("checkout.country.required", null, LocaleContextHolder.getLocale()));
        }
        // 已登录会员的订单邮箱固定为会员邮箱；其他顾客必须填，否则下单后查不了物流、也收不到通知
        var member = members.current(httpSession);
        if (member != null) {
            form.setEmail(member.getEmail());
        } else if (form.getEmail() == null) {
            binding.rejectValue("email", "required",
                    messages.getMessage("checkout.email.required", null, LocaleContextHolder.getLocale()));
        }
        checkCityAndPostalCode(form, binding);
        CartView view = view();
        if (view.isEmpty()) {
            return "redirect:/cart";
        }
        model.addAttribute("countries", Countries.list(LocaleContextHolder.getLocale()));
        if (binding.hasErrors()) {
            model.addAttribute("cart", view);
            model.addAttribute("tax", taxes.quote(view.country(), form.getRegion(), view.subtotal(), view.shipping()));
            return "store/checkout";
        }
        try {
            Currency currency = LocaleConfig.currentCurrency();
            boolean online = gateways.anyEnabledFor(currency);
            CustomerOrder order = orderPlacer.place(cart, form, currency, online);
            if (online && order.getStatus() == OrderStatus.PENDING_PAYMENT) {
                String url = paymentFlow.startPayment(order, cart, siteUrls.baseUrl(), LocaleConfig.isEnglish(), form.getPaymentProvider());
                httpSession.setAttribute(PaymentController.PENDING_ORDER, order.getOrderNo());
                return "redirect:" + url;
            }
            // 通过 flash 传递，避免任何人凭订单号查看他人的收货信息
            flash.addFlashAttribute("order", order);
            return "redirect:/order-success";
        } catch (BusinessException e) {
            CartView current = view();
            model.addAttribute("cart", current);
            model.addAttribute("tax", taxes.quote(current.country(), form.getRegion(), current.subtotal(), current.shipping()));
            model.addAttribute("error", advice.message(e));
            return "store/checkout";
        }
    }

    /** 必须填邮编的国家、可以不填城市的国家：结账页脚本据此切换必填。 */
    @ModelAttribute("postalCodeCountries")
    public String postalCodeCountries() {
        return String.join(",", PostalAddresses.postalCodeCountries());
    }

    @ModelAttribute("cityOptionalCountries")
    public String cityOptionalCountries() {
        return String.join(",", PostalAddresses.CITY_OPTIONAL);
    }

    private void checkCityAndPostalCode(CheckoutForm form, BindingResult binding) {
        if (binding.hasFieldErrors("country")) {
            return;
        }
        Locale locale = LocaleContextHolder.getLocale();
        if (PostalAddresses.cityRequired(form.getCountry()) && (form.getCity() == null || form.getCity().isBlank())) {
            binding.rejectValue("city", "required", messages.getMessage("checkout.city.required", null, locale));
        }
        boolean missing = PostalAddresses.normalizePostalCode(form.getPostalCode()) == null;
        if (missing && PostalAddresses.postalCodeRequired(form.getCountry())) {
            binding.rejectValue("postalCode", "required", messages.getMessage("checkout.postalCode.required", null, locale));
        } else if (!PostalAddresses.postalCodeValid(form.getCountry(), form.getPostalCode())) {
            binding.rejectValue("postalCode", "invalid", messages.getMessage("checkout.postalCode.invalid",
                    new Object[]{Countries.name(form.getCountry(), locale)}, locale));
        }
    }

    /** 运费按哪个国家算：顾客选过的，否则按前台默认（英文前台美国，中文前台中国）。 */
    private String shipCountry() {
        Object chosen = session.getAttribute(SHIP_COUNTRY);
        if (chosen != null) {
            return chosen.toString();
        }
        return LocaleConfig.isEnglish() ? "US" : "CN";
    }

    private CartView view() {
        return orderService.view(cart, LocaleConfig.currentCurrency(), shipCountry());
    }
}
