package com.ergo.connect.masterdata.access;

import java.util.List;
import java.util.Set;

import com.ergo.connect.common.validation.NotInvisiblyBlank;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** A company's contacts and who is responsible for which role (client items 12 and 13, decision D2). */
public final class CompanyContactDtos {

	private CompanyContactDtos() {
	}

	/** The five roles the client listed; each names exactly one responsible person per company. */
	public enum ContactRole {
		COMMERCIAL, QUALITY, ACCOUNTS, LOGISTICS, MANAGEMENT
	}

	/** One contact besides the main one; {@code id} is empty for a new one. */
	public record ContactInput(Long id, @NotInvisiblyBlank @Size(max = 200) String name, @Size(max = 100) String jobTitle,
			@NotInvisiblyBlank @Email @Size(max = 254) String email, @Size(max = 30) String phone,
			@NotNull @Size(max = 5) List<@NotNull ContactRole> roles) {
	}

	/**
	 * The whole of a company's contacts: what is not listed here is removed. {@code version} is the one the caller read:
	 * a save made on an older state is refused instead of undoing somebody else's change.
	 */
	public record ContactsRequest(@NotNull Long version, @NotNull @Size(max = 5) List<@NotNull ContactRole> mainContactRoles,
			@NotNull @Size(max = 20) List<@NotNull @Valid ContactInput> contacts) {
	}

	public record ContactView(long id, String name, String jobTitle, String email, String phone, Set<ContactRole> roles) {
	}

	/** {@code editable}: whether the caller may change them now, by the same check that enforces it. */
	public record ContactsView(long version, Set<ContactRole> mainContactRoles, List<ContactView> contacts,
			boolean editable) {
	}

}
