package com.javastorm.shop.service;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 收货地址里城市和邮编的核对。只核对邮编格式，不核对邮编和城市是否对应。
 * 表里没有的国家不强制填邮编（有些国家 / 地区没有邮编，如香港、阿联酋）。
 */
public final class PostalAddresses {

    /** 地址习惯写成一行、不强制单独填城市的国家 / 地区。 */
    public static final Set<String> CITY_OPTIONAL = Set.of("CN", "HK", "MO", "TW", "SG");

    private static final Map<String, Pattern> FORMATS = new HashMap<>();

    static {
        FORMATS.put("US", Pattern.compile("\\d{5}(-\\d{4})?"));
        FORMATS.put("CA", Pattern.compile("[A-Z]\\d[A-Z] ?\\d[A-Z]\\d"));
        FORMATS.put("GB", Pattern.compile("[A-Z]{1,2}\\d[A-Z\\d]? ?\\d[A-Z]{2}"));
        FORMATS.put("IE", Pattern.compile("[A-Z]\\d[\\dW] ?[A-Z\\d]{4}"));
        FORMATS.put("NL", Pattern.compile("\\d{4} ?[A-Z]{2}"));
        FORMATS.put("PL", Pattern.compile("\\d{2}-?\\d{3}"));
        FORMATS.put("PT", Pattern.compile("\\d{4}-?\\d{3}"));
        FORMATS.put("JP", Pattern.compile("\\d{3}-?\\d{4}"));
        FORMATS.put("LU", Pattern.compile("(L-?)?\\d{4}"));
        FORMATS.put("SI", Pattern.compile("(SI-?)?\\d{4}"));
        FORMATS.put("LV", Pattern.compile("(LV-?)?\\d{4}"));
        FORMATS.put("LT", Pattern.compile("(LT-?)?\\d{5}"));
        for (String c : new String[]{"SE", "CZ", "SK", "GR"}) {
            FORMATS.put(c, Pattern.compile("\\d{3} ?\\d{2}"));
        }
        for (String c : new String[]{"DE", "FR", "IT", "ES", "FI", "EE", "HR"}) {
            FORMATS.put(c, Pattern.compile("\\d{5}"));
        }
        for (String c : new String[]{"BE", "AT", "CH", "DK", "NO", "HU", "BG", "CY", "AU", "NZ"}) {
            FORMATS.put(c, Pattern.compile("\\d{4}"));
        }
        FORMATS.put("RO", Pattern.compile("\\d{6}"));
    }

    private PostalAddresses() {
    }

    /** 必须填邮编的国家代码。 */
    public static Set<String> postalCodeCountries() {
        return Set.copyOf(FORMATS.keySet());
    }

    public static boolean cityRequired(String country) {
        return country != null && !CITY_OPTIONAL.contains(country.toUpperCase(Locale.ROOT));
    }

    public static boolean postalCodeRequired(String country) {
        return country != null && FORMATS.containsKey(country.toUpperCase(Locale.ROOT));
    }

    /** 去掉首尾空格、合并中间空格、转大写；空白返回 null。 */
    public static String normalizePostalCode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    /** 填了邮编时格式是否正确；没填、或表里没有这个国家时返回 true。 */
    public static boolean postalCodeValid(String country, String value) {
        String code = normalizePostalCode(value);
        if (code == null || country == null) {
            return true;
        }
        Pattern format = FORMATS.get(country.toUpperCase(Locale.ROOT));
        return format == null || format.matcher(code).matches();
    }
}
