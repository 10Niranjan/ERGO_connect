package com.ergo.connect.common.config;

import java.math.BigDecimal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.deser.jdk.NumberDeserializers;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.module.SimpleModule;

/**
 * Refuses (400) a decimal with more than {@value BoundedBigDecimalDeserializer#MAX_DIGITS} digits before or after the
 * point, for every request body at once. {@code @Digits} computes its digit counts in an {@code int} that overflows on
 * an exponent such as {@code 1E+2147483647}, so it let such a number through to a 500. Every decimal a client sends
 * has a far smaller {@code @Digits} limit (RequestNumbersAreBoundedTest), so no real value is refused here.
 */
@Configuration(proxyBeanMethods = false)
class JsonNumbersConfig {

	@Bean
	JacksonModule boundedBigDecimals() {
		return new SimpleModule("bounded-big-decimals").addDeserializer(BigDecimal.class, new BoundedBigDecimalDeserializer());
	}

	static class BoundedBigDecimalDeserializer extends NumberDeserializers.BigDecimalDeserializer {

		static final int MAX_DIGITS = 30;

		@Override
		public BigDecimal deserialize(JsonParser p, DeserializationContext ctxt) {
			BigDecimal value = super.deserialize(p, ctxt);
			if (value != null && value.signum() == 0 && Math.abs((long) value.scale()) > MAX_DIGITS) { // 0E+2147483647
				throw InvalidFormatException.from(p, "Number out of range", value, BigDecimal.class);
			}
			if (value != null && value.signum() != 0) {
				// counted on the digits, all in long: stripTrailingZeros() itself overflows on 100E+2147483647 (review A1)
				String unscaled = value.unscaledValue().abs().toString(); // at most Jackson's 1000-digit number limit
				int zeros = 0;
				while (unscaled.charAt(unscaled.length() - 1 - zeros) == '0') { // signum != 0: a non-zero digit exists
					zeros++;
				}
				long fractionDigits = (long) value.scale() - zeros;
				long integerDigits = unscaled.length() - zeros - fractionDigits;
				if (integerDigits > MAX_DIGITS || fractionDigits > MAX_DIGITS) {
					throw InvalidFormatException.from(p, "Number out of range", value, BigDecimal.class);
				}
			}
			return value;
		}

	}

}
