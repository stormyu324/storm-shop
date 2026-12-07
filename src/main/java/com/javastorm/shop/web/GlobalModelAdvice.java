package com.javastorm.shop.web;

import com.javastorm.shop.config.LocaleConfig;
import com.javastorm.shop.domain.Currency;
import com.javastorm.shop.payment.PaymentGatewayRegistry;
import com.javastorm.shop.service.BusinessException;
import com.javastorm.shop.service.Cart;
import com.javastorm.shop.service.RecommendationService;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.ModelAndView;

/** 只作用于网页（web 包），接口（api 包）有自己的错误处理。 */
@ControllerAdvice(basePackages = "com.javastorm.shop.web")
public class GlobalModelAdvice {

    private final Cart cart;
    private final MessageSource messages;
    private final PaymentGatewayRegistry gateways;
    private final RecommendationService recommendations;

    public GlobalModelAdvice(Cart cart, MessageSource messages, PaymentGatewayRegistry gateways,
                             RecommendationService recommendations) {
        this.cart = cart;
        this.messages = messages;
        this.gateways = gateways;
        this.recommendations = recommendations;
    }

    @ModelAttribute("cartCount")
    public int cartCount() {
        return cart.getTotalQuantity();
    }

    /** 前台是否为英文（美元）模式。 */
    @ModelAttribute("en")
    public boolean english() {
        return LocaleConfig.isEnglish();
    }

    @ModelAttribute("currency")
    public Currency currency() {
        return LocaleConfig.currentCurrency();
    }

    /** 是否显示 AI 导购。 */
    @ModelAttribute("aiShopping")
    public boolean aiShopping() {
        return recommendations.isEnabled();
    }

    /** 当前币种是否开通任意在线支付（Stripe / PayPal）。 */
    @ModelAttribute("onlinePayment")
    public boolean onlinePayment() {
        return gateways.anyEnabledFor(LocaleConfig.currentCurrency());
    }

    /**
     * 英文前台是否提供欧元切换：开了在线支付却没有一个通道接受欧元时不提供，
     * 否则欧元订单只能走线下收款。完全不开在线支付（全部线下收款）时照常提供。
     */
    @ModelAttribute("euroAvailable")
    public boolean euroAvailable() {
        return gateways.anyEnabledFor(Currency.EUR) || !gateways.anyEnabledFor(Currency.USD);
    }

    /** 当前币种已启用的在线支付通道列表（如 ["stripe", "paypal"]）。 */
    @ModelAttribute("paymentProviders")
    public java.util.List<String> paymentProviders() {
        return gateways.enabledProvidersFor(LocaleConfig.currentCurrency());
    }

    @ExceptionHandler(BusinessException.class)
    public ModelAndView businessError(BusinessException e) {
        return errorPage(message(e));
    }

    /** 兜底：后台改订单状态、编辑商品时与下单等操作同时修改了同一条数据。 */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ModelAndView concurrentModification() {
        return errorPage(messages.getMessage("error.concurrent", null, "数据刚被其他操作修改过，请刷新页面后重试",
                LocaleContextHolder.getLocale()));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ModelAndView uploadTooLarge() {
        return errorPage("上传的文件太大（单个图片最大 10MB，单次合计最大 50MB）");
    }

    /** 按当前语言取错误消息；没有 code 的后台错误直接用中文原文。 */
    public String message(BusinessException e) {
        if (e.getCode() == null) {
            return e.getMessage();
        }
        return messages.getMessage(e.getCode(), e.getArgs(), e.getMessage(), LocaleContextHolder.getLocale());
    }

    private ModelAndView errorPage(String message) {
        ModelAndView mv = new ModelAndView("error-page");
        mv.addObject("message", message);
        mv.addObject("cartCount", cart.getTotalQuantity());
        mv.addObject("en", LocaleConfig.isEnglish());
        mv.addObject("currency", LocaleConfig.currentCurrency());
        return mv;
    }
}
