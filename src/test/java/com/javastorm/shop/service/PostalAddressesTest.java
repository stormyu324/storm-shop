package com.javastorm.shop.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class PostalAddressesTest {

    @ParameterizedTest
    @CsvSource({"US,94105,true", "US,94105-1234,true", "US,9410,false", "CA,k1a 0b1,true", "CA,K1A0B1,true", "CA,12345,false",
            "GB,SW1A 1AA,true", "GB,M1 1AE,true", "GB,12345,false", "DE,10115,true", "DE,1011,false", "FR,75001,true",
            "NL,1012 AB,true", "NL,1012,false", "IE,D02 X285,true", "PL,00-001,true", "PT,1000-001,true", "SE,111 22,true",
            "AT,1010,true", "AE,anything,true"})
    void checksFormatPerCountry(String country, String code, boolean valid) {
        assertThat(PostalAddresses.postalCodeValid(country, code)).isEqualTo(valid);
    }
}
