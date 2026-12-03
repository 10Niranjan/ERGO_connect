package com.ergo.connect.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.ergo.connect.IntegrationTest;
import com.ergo.connect.TestRfq;
import com.ergo.connect.TestUsers;

import tools.jackson.databind.json.JsonMapper;

/** A decimal with an absurd exponent is a 400 in every module, never a 500 (@Digits overflows on it). */
@IntegrationTest
class JsonNumbersConfigTests {

	private static final List<String> ABSURD = List.of("1E+2147483647", "1E+2147483640", "-1E+2147483647", "1E-2147483647",
			"1E+100000", "\"1E+2147483647\"",
			"100E+2147483647", "1000E+2147483647", "\"100E+2147483647\"", "0E+2147483647", "0E-2147483647"); // review A1

	record Box(BigDecimal value) {
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JsonMapper json;

	@Test
	void theApplicationsMapperRefusesAbsurdNumbersAndKeepsRealOnes() {
		for (String number : ABSURD) {
			assertThatThrownBy(() -> json.readValue("{\"value\": " + number + "}", Box.class)).as(number)
				.hasMessageContaining("Number out of range");
		}
		String thirtyDigits = "1".repeat(30);
		assertThat(json.readValue("{\"value\": " + thirtyDigits + "}", Box.class).value()).isEqualByComparingTo(thirtyDigits);
		assertThat(json.readValue("{\"value\": 0." + "1".repeat(30) + "}", Box.class).value()).isNotNull();
		assertThat(json.readValue("{\"value\": 1" + "0".repeat(40) + "E-40}", Box.class).value()).isEqualByComparingTo("1");
		assertThat(json.readValue("{\"value\": 99.5}", Box.class).value()).isEqualByComparingTo("99.5");
		assertThat(json.readValue("{\"value\": 1.50}", Box.class).value()).isEqualByComparingTo("1.5");
		assertThat(json.readValue("{\"value\": 1000}", Box.class).value()).isEqualByComparingTo("1000");
		assertThat(json.readValue("{\"value\": 1E+29}", Box.class).value()).isEqualByComparingTo("1E+29"); // 30 digits
		assertThat(json.readValue("{\"value\": 0E+3}", Box.class).value()).isZero();
		assertThatThrownBy(() -> json.readValue("{\"value\": 1E+30}", Box.class)).hasMessageContaining("Number out of range");
		assertThat(json.readValue("{\"value\": null}", Box.class).value()).isNull();
		assertThatThrownBy(() -> json.readValue("{\"value\": " + "1".repeat(31) + "}", Box.class)).hasMessageContaining("Number out of range");
		assertThatThrownBy(() -> json.readValue("{\"value\": 0." + "1".repeat(31) + "}", Box.class)).hasMessageContaining("Number out of range");
	}

	@Test
	void aRequestWithAnAbsurdPriceIsRefusedNotAnError() throws Exception {
		TestUsers users = new TestUsers(jdbc, mvc);
		long customer = users.company("CUSTOMER");
		var buyer = users.login(customer, "CUSTOMER_RFQ");
		String form = TestRfq.form(users.currency("INR"), "PN-ABSURD");
		assertThat(form).contains("99.5");
		int control = mvc.perform(post("/api/rfqs").header(HttpHeaders.AUTHORIZATION, buyer.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(form)).andReturn().getResponse().getStatus();
		assertThat(control).as("the same form with a real price").isEqualTo(201); // review A4
		for (String number : ABSURD) {
			int status = mvc.perform(post("/api/rfqs").header(HttpHeaders.AUTHORIZATION, buyer.bearer())
				.contentType(MediaType.APPLICATION_JSON)
				.content(form.replace("99.5", number))).andReturn().getResponse().getStatus();
			assertThat(status).as(number).isEqualTo(400);
		}
	}

}
