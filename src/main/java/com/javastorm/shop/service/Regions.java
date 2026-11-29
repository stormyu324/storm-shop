package com.javastorm.shop.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 按州 / 省收销售税的国家的州 / 省代码（美国 USPS 两位代码、加拿大省和地区代码）。
 * 用来核对顾客填写的州：乱填一个不存在的代码会查不到税率，导致少收税。其他国家不核对。
 */
public final class Regions {

    private static final Map<String, Map<String, String>> REGIONS = Map.of(
            "US", ordered(
                    "AL", "Alabama", "AK", "Alaska", "AZ", "Arizona", "AR", "Arkansas", "CA", "California",
                    "CO", "Colorado", "CT", "Connecticut", "DE", "Delaware", "DC", "District of Columbia",
                    "FL", "Florida", "GA", "Georgia", "HI", "Hawaii", "ID", "Idaho", "IL", "Illinois",
                    "IN", "Indiana", "IA", "Iowa", "KS", "Kansas", "KY", "Kentucky", "LA", "Louisiana",
                    "ME", "Maine", "MD", "Maryland", "MA", "Massachusetts", "MI", "Michigan", "MN", "Minnesota",
                    "MS", "Mississippi", "MO", "Missouri", "MT", "Montana", "NE", "Nebraska", "NV", "Nevada",
                    "NH", "New Hampshire", "NJ", "New Jersey", "NM", "New Mexico", "NY", "New York",
                    "NC", "North Carolina", "ND", "North Dakota", "OH", "Ohio", "OK", "Oklahoma", "OR", "Oregon",
                    "PA", "Pennsylvania", "RI", "Rhode Island", "SC", "South Carolina", "SD", "South Dakota",
                    "TN", "Tennessee", "TX", "Texas", "UT", "Utah", "VT", "Vermont", "VA", "Virginia",
                    "WA", "Washington", "WV", "West Virginia", "WI", "Wisconsin", "WY", "Wyoming",
                    "AS", "American Samoa", "GU", "Guam", "MP", "Northern Mariana Islands", "PR", "Puerto Rico",
                    "VI", "U.S. Virgin Islands", "AA", "Armed Forces Americas", "AE", "Armed Forces Europe",
                    "AP", "Armed Forces Pacific"),
            "CA", ordered(
                    "AB", "Alberta", "BC", "British Columbia", "MB", "Manitoba", "NB", "New Brunswick",
                    "NL", "Newfoundland and Labrador", "NS", "Nova Scotia", "NT", "Northwest Territories",
                    "NU", "Nunavut", "ON", "Ontario", "PE", "Prince Edward Island", "QC", "Quebec",
                    "SK", "Saskatchewan", "YT", "Yukon"));

    private Regions() {
    }

    private static Map<String, String> ordered(String... codeAndName) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < codeAndName.length; i += 2) {
            m.put(codeAndName[i], codeAndName[i + 1]);
        }
        return m;
    }

    /** 这个国家有没有内置的州 / 省代码表（有才核对）。 */
    public static boolean known(String country) {
        return country != null && REGIONS.containsKey(country.toUpperCase(Locale.ROOT));
    }

    /** 国家没有内置代码表时一律视为有效。 */
    public static boolean isValid(String country, String region) {
        if (!known(country)) {
            return true;
        }
        return region != null && REGIONS.get(country.toUpperCase(Locale.ROOT)).containsKey(region.toUpperCase(Locale.ROOT));
    }

    public record Region(String code, String name) {
    }

    public static List<Region> list(String country) {
        if (!known(country)) {
            return List.of();
        }
        return REGIONS.get(country.toUpperCase(Locale.ROOT)).entrySet().stream()
                .map(e -> new Region(e.getKey(), e.getValue())).toList();
    }
}
