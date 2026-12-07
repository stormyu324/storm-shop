package com.javastorm.shop.config;

import com.javastorm.shop.domain.Currency;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.i18n.CookieLocaleResolver;
import org.springframework.web.servlet.i18n.LocaleChangeInterceptor;

import java.time.Duration;
import java.util.Locale;

/**
 * 前台语言：中文（人民币结算）/ English（美元或欧元结算）。
 * 访问任意页面带上 ?lang=en 或 ?lang=zh 即可切换语言；英文前台再用 ?cur=USD 或 ?cur=EUR 切换币种。
 * 选择都记在 cookie 里。
 */
@Configuration
public class LocaleConfig implements WebMvcConfigurer {

    static final String CURRENCY_COOKIE = "shop_cur";
    static final String CURRENCY_PARAM = "cur";
    private static final String CURRENCY_ATTR = LocaleConfig.class.getName() + ".currency";

    @Bean
    public LocaleResolver localeResolver() {
        CookieLocaleResolver resolver = new CookieLocaleResolver("shop_lang");
        resolver.setDefaultLocale(Locale.SIMPLIFIED_CHINESE);
        resolver.setCookieMaxAge(Duration.ofDays(365));
        return resolver;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        LocaleChangeInterceptor interceptor = new LocaleChangeInterceptor();
        interceptor.setParamName("lang");
        interceptor.setIgnoreInvalidLocale(true);
        registry.addInterceptor(interceptor);
        registry.addInterceptor(new CurrencyChangeInterceptor());
    }

    /** 英文前台可选的结算币种（中文前台固定人民币）。 */
    private static Currency foreignCurrency(String value) {
        if (value == null) {
            return null;
        }
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "USD" -> Currency.USD;
            case "EUR" -> Currency.EUR;
            default -> null;
        };
    }

    /** 处理 ?cur=EUR / ?cur=USD：记进 cookie，本次请求立即生效。 */
    static class CurrencyChangeInterceptor implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            Currency chosen = foreignCurrency(request.getParameter(CURRENCY_PARAM));
            if (chosen != null) {
                request.setAttribute(CURRENCY_ATTR, chosen);
                Cookie cookie = new Cookie(CURRENCY_COOKIE, chosen.name());
                cookie.setPath("/");
                cookie.setMaxAge((int) Duration.ofDays(365).toSeconds());
                cookie.setHttpOnly(true);
                cookie.setSecure(request.isSecure());
                cookie.setAttribute("SameSite", "Lax");
                response.addCookie(cookie);
            }
            return true;
        }
    }

    /** 英文前台顾客选的币种：本次请求刚切换的优先，其次 cookie，默认美元。 */
    private static Currency chosenForeignCurrency() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes servlet)) {
            return Currency.USD;
        }
        HttpServletRequest request = servlet.getRequest();
        if (request.getAttribute(CURRENCY_ATTR) instanceof Currency c) {
            return c;
        }
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (CURRENCY_COOKIE.equals(cookie.getName())) {
                    Currency c = foreignCurrency(cookie.getValue());
                    if (c != null) {
                        return c;
                    }
                }
            }
        }
        return Currency.USD;
    }

    public static boolean isEnglish() {
        return isEnglish(LocaleContextHolder.getLocale());
    }

    public static boolean isEnglish(Locale locale) {
        return "en".equals(locale.getLanguage());
    }

    public static Currency currentCurrency() {
        return isEnglish() ? chosenForeignCurrency() : Currency.CNY;
    }
}
