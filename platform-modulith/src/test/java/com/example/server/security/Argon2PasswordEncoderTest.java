package com.example.server.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Argon2PasswordEncoderTest {

  private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder();

  @Test
  @DisplayName("Encodes and verifies matching passwords while rejecting mismatches and null inputs")
  void testEncodeMatchesAndNullGuards() {
    assertThatThrownBy(() -> encoder.encode(null)).isInstanceOf(IllegalArgumentException.class);

    String encoded = encoder.encode("correct-horse-battery");
    assertThat(encoder.matches("correct-horse-battery", encoded)).isTrue();
    assertThat(encoder.matches("wrong-password", encoded)).isFalse();
    assertThat(encoder.matches(null, encoded)).isFalse();
    assertThat(encoder.matches("pw", null)).isFalse();
    assertThat(encoder.matches(null, null)).isFalse();
  }

  @Test
  @DisplayName("Parses stored m=, t=, p= parameters dynamically when matching")
  void testParsesStoredCostParameters() {
    String encodedM1024 = "$argon2id$v=19$m=1024,t=2,p=1$MDEyMzQ1Njc4OWFiY2RlZg$Zgx+df2VYXszGewRd2+Nyaev3/nfJ6Qw7gcEhSNF1f8";
    String encodedM512 = "$argon2id$v=19$m=512,t=3,p=2$ZmVkY2JhOTg3NjU0MzIxMA$JFTAMZJXIeNLnlp6OKo2zknSUA+sqb5yCEatcLkERt0";

    assertThat(encoder.matches("custom-params-pw", encodedM1024)).isTrue();
    assertThat(encoder.matches("wrong", encodedM1024)).isFalse();

    assertThat(encoder.matches("other-cost-pw", encodedM512)).isTrue();
    assertThat(encoder.matches("wrong", encodedM512)).isFalse();
  }

  @Test
  @DisplayName("Returns false without throwing on malformed Base64, missing fields, or excessive parameters")
  void testMalformedInputsReturnFalse() {
    assertThat(encoder.matches("pw", "not-argon2")).isFalse();
    assertThat(encoder.matches("pw", "$argon2id$v=19$m=1024,t=2,p=1$!!!notbase64!!!$abc")).isFalse();
    assertThat(encoder.matches("pw", "$argon2id$v=19$m=1024,t=2,p=1$AAAA$!!!badbase64!!!")).isFalse();
    assertThat(encoder.matches("pw", "$argon2id$v=18$m=1024,t=2,p=1$AAAA$AAAA")).isFalse();
    assertThat(encoder.matches("pw", "$argon2id$v=19$m=1024,t=2$AAAA$AAAA")).isFalse();
    assertThat(encoder.matches("pw", "$argon2id$v=19$m=2147483647,t=2,p=1$AAAA$AAAA")).isFalse();
    assertThat(encoder.matches("pw", "$argon2id$v=19$m=abc,t=2,p=1$AAAA$AAAA")).isFalse();
    assertThat(encoder.matches("pw", "$argon2id$v=19$m=1024,t=2,p=1$AAAA$")).isFalse();
  }
}
