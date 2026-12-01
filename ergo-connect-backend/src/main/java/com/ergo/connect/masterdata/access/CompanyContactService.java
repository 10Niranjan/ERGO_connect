package com.ergo.connect.masterdata.access;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ergo.connect.common.audit.AuditLogService;
import com.ergo.connect.common.exception.ApiException;
import com.ergo.connect.common.security.CompanyType;
import com.ergo.connect.common.security.CurrentUser;
import com.ergo.connect.common.validation.Blank;
import com.ergo.connect.masterdata.access.CompanyContactDtos.ContactInput;
import com.ergo.connect.masterdata.access.CompanyContactDtos.ContactRole;
import com.ergo.connect.masterdata.access.CompanyContactDtos.ContactView;
import com.ergo.connect.masterdata.access.CompanyContactDtos.ContactsRequest;
import com.ergo.connect.masterdata.access.CompanyContactDtos.ContactsView;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import tools.jackson.databind.json.JsonMapper;

/**
 * Contacts and contact roles of a company (client items 12 and 13, decision D2). Who may see them and who may change
 * them is CompanyService's rule for the company itself: its record scope, its edit right, and nothing while
 * Management decides. Companies maintain their own (confirmation C3) but cannot leave a filled role without anybody.
 */
@Service
@Transactional
public class CompanyContactService {

	private final CompanyService companies;

	private final CompanyContactRepository contacts;

	private final CompanyContactRoleRepository roles;

	private final AuditLogService audit;

	private final EntityManager entityManager;

	private final JsonMapper json;

	CompanyContactService(CompanyService companies, CompanyContactRepository contacts, CompanyContactRoleRepository roles,
			AuditLogService audit, EntityManager entityManager, JsonMapper json) {
		this.companies = companies;
		this.contacts = contacts;
		this.roles = roles;
		this.audit = audit;
		this.entityManager = entityManager;
		this.json = json;
	}

	@Transactional(readOnly = true)
	public ContactsView get(long companyId) {
		CurrentUser me = CurrentUser.get();
		return view(me, companies.scoped(me, companyId));
	}

	/** Replaces the company's contacts with the request's: kept ones by id, new ones without, the rest removed. */
	public ContactsView save(long companyId, ContactsRequest request) {
		CurrentUser me = CurrentUser.get();
		Company company = companies.scoped(me, companyId);
		companies.requireEditable(me, company);
		if (!request.version().equals(company.rowVersion)) {
			throw ApiException.conflict("Someone else changed this company in the meantime. Reload it and try again.");
		}
		Set<ContactRole> wanted = validate(request);

		Map<Long, CompanyContact> existing = contacts.findByCompanyIdOrderById(companyId)
			.stream()
			.collect(Collectors.toMap(c -> c.id, c -> c, (a, b) -> a, LinkedHashMap::new));
		Map<ContactRole, CompanyContactRole> assigned = roles.findByCompanyId(companyId)
			.stream()
			.collect(Collectors.toMap(r -> r.role, r -> r, (a, b) -> a, () -> new EnumMap<>(ContactRole.class)));
		if (me.companyType() != CompanyType.ERGO) {
			Set<ContactRole> emptied = EnumSet.noneOf(ContactRole.class);
			emptied.addAll(assigned.keySet());
			emptied.removeAll(wanted);
			if (!emptied.isEmpty()) {
				throw ApiException.unprocessable("Somebody must stay responsible for: " + names(emptied));
			}
			// "the main contact" is not somebody while it has no name or email: no role it does not already hold
			Set<ContactRole> toNobody = EnumSet.noneOf(ContactRole.class);
			toNobody.addAll(request.mainContactRoles());
			toNobody.removeAll(rolesOf(assigned.values(), null));
			if (!toNobody.isEmpty() && (Blank.is(company.primaryContactName) || Blank.is(company.primaryContactEmail))) {
				throw ApiException.unprocessable(
						"Fill in the main contact's name and email before giving them: " + names(toNobody));
			}
		}
		String before = summary(existing.values(), assigned.values());

		Map<ContactRole, Long> holder = new EnumMap<>(ContactRole.class); // null value = the main contact
		request.mainContactRoles().forEach(role -> holder.put(role, null));
		List<CompanyContact> kept = new ArrayList<>();
		for (ContactInput input : request.contacts()) {
			CompanyContact contact = input.id() == null ? new CompanyContact() : existing.remove(input.id());
			if (contact == null) {
				throw ApiException.unprocessable("A contact does not belong to this company, or is listed twice");
			}
			contact.companyId = companyId;
			contact.name = Blank.clean(input.name());
			contact.jobTitle = Blank.clean(input.jobTitle());
			contact.email = Blank.clean(input.email());
			contact.phone = Blank.clean(input.phone());
			contacts.save(contact);
			kept.add(contact);
			input.roles().forEach(role -> holder.put(role, contact.id));
		}
		// roles move off a contact before it is deleted: updates and role deletes reach the database first
		assigned.values().stream().filter(r -> !holder.containsKey(r.role)).forEach(roles::delete);
		List<CompanyContactRole> now = new ArrayList<>();
		holder.forEach((role, contactId) -> {
			CompanyContactRole row = assigned.get(role);
			if (row == null) {
				row = new CompanyContactRole();
				row.companyId = companyId;
				row.role = role;
				row.contactId = contactId;
				roles.save(row);
			}
			else if (!Objects.equals(row.contactId, contactId)) {
				row.contactId = contactId;
			}
			now.add(row);
		});
		existing.values().forEach(contacts::delete); // what the request no longer lists

		String after = summary(kept, now);
		if (!after.equals(before)) {
			// the readable history of who was responsible (SRS §15): the row events alone name only ids
			audit.record(Company.class, companyId, "CONTACTS_UPDATED", "contacts", before, after);
			// a send for approval, a decision or a save made on the old state must not pass over this change; the version
			// moves now, so the response already carries the new one
			entityManager.lock(company, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
		}
		entityManager.flush();
		return view(me, company);
	}

	/** Every role at most once across all contacts, and each further contact holds at least one. */
	private static Set<ContactRole> validate(ContactsRequest request) {
		Set<ContactRole> seen = EnumSet.noneOf(ContactRole.class);
		List<ContactRole> all = new ArrayList<>(request.mainContactRoles());
		for (ContactInput contact : request.contacts()) {
			if (contact.roles().isEmpty()) {
				throw ApiException.unprocessable("Give " + Blank.clean(contact.name()) + " at least one role, or remove them");
			}
			all.addAll(contact.roles());
		}
		for (ContactRole role : all) {
			if (!seen.add(role)) {
				throw ApiException.unprocessable("Only one person can be responsible for " + names(Set.of(role)));
			}
		}
		return seen;
	}

	private ContactsView view(CurrentUser me, Company company) {
		List<CompanyContactRole> assigned = roles.findByCompanyId(company.id);
		return new ContactsView(company.rowVersion, rolesOf(assigned, null),
				views(contacts.findByCompanyIdOrderById(company.id), assigned), companies.editableNow(me, company));
	}

	private static List<ContactView> views(Collection<CompanyContact> people, Collection<CompanyContactRole> assigned) {
		return people.stream()
			.sorted(Comparator.comparing(c -> c.id))
			.map(c -> new ContactView(c.id, c.name, c.jobTitle, c.email, c.phone, rolesOf(assigned, c.id)))
			.toList();
	}

	private static Set<ContactRole> rolesOf(Collection<CompanyContactRole> assigned, Long contactId) {
		return assigned.stream()
			.filter(r -> Objects.equals(r.contactId, contactId))
			.map(r -> r.role)
			.collect(Collectors.toCollection(() -> EnumSet.noneOf(ContactRole.class)));
	}

	/** What the audit trail keeps of a company's contacts, as JSON: no field or typed text can pass for another. */
	private record Snapshot(Set<ContactRole> mainContactRoles, List<ContactView> contacts) {
	}

	private String summary(Collection<CompanyContact> people, Collection<CompanyContactRole> assigned) {
		return json.writeValueAsString(new Snapshot(rolesOf(assigned, null), views(people, assigned)));
	}

	static String names(Set<ContactRole> roles) {
		return roles.stream().sorted().map(r -> r.name().toLowerCase(Locale.ROOT)).collect(Collectors.joining(", "));
	}

}
