package com.ergo.connect.masterdata.access;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

/** Test helper: every contact role names somebody, which a company needs before it can be sent for approval. */
final class Contacts {

	private static final String ALL_TO_MAIN = """
			{"version": %d, "mainContactRoles": ["COMMERCIAL", "QUALITY", "ACCOUNTS", "LOGISTICS", "MANAGEMENT"], "contacts": []}""";

	private Contacts() {
	}

	static void allToMain(MockMvc mvc, String token, long companyId) throws Exception {
		long version = JsonPath.<Number>read(
				mvc.perform(get("/api/companies/{id}/contacts", companyId).header(HttpHeaders.AUTHORIZATION, token))
					.andReturn().getResponse().getContentAsString(), "$.version").longValue();
		mvc.perform(put("/api/companies/{id}/contacts", companyId).header(HttpHeaders.AUTHORIZATION, token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(ALL_TO_MAIN.formatted(version))).andExpect(status().isOk());
	}

}
