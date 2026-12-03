package com.ergo.connect.masterdata.access;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ergo.connect.common.event.NotificationKind;
import com.ergo.connect.common.event.Notifier;
import com.ergo.connect.common.event.Recipients;
import com.ergo.connect.common.security.CurrentUser;
import com.ergo.connect.common.security.Role;

/**
 * An ERGO Admin administers accounts and can "Login as" users, and could so reach what only Management may see
 * (confirmation C1). Nothing is blocked, but every Manager, and the person concerned, is told (owner's decisions
 * 2026-12-01 and 2026-12-03): in the app, and by email because somebody just locked out cannot read the app. The
 * accounts are named by number as well: an Admin can rename them. Mails go out after the commit and never undo the act.
 */
@Component
class ManagementAlerts {

	private static final Logger log = LoggerFactory.getLogger(ManagementAlerts.class);

	private final UserRepository users;

	private final Notifier notifier;

	private final PasswordResetMailer mailer;

	ManagementAlerts(UserRepository users, Notifier notifier, PasswordResetMailer mailer) {
		this.users = users;
		this.notifier = notifier;
		this.mailer = mailer;
	}

	static boolean isManager(User user) {
		return user.roles.contains(Role.ERGO_MANAGEMENT);
	}

	/**
	 * Who must hear of it, as the accounts are BEFORE the act: the person concerned at the address they have now, and
	 * every Manager - also the deactivated ones when no other is left. Worked out before a change, or an Admin could first
	 * deactivate, remove or re-address everybody who would be told.
	 */
	Set<String> witnesses(User concerned) {
		long actor = CurrentUser.get().userId();
		List<User> managers = users.findHolding(Role.ERGO_MANAGEMENT).stream().filter(u -> u.id != actor).toList();
		boolean anyActive = managers.stream().anyMatch(u -> u.active);
		Set<String> addresses = managers.stream()
			.filter(u -> u.active || !anyActive)
			.map(u -> u.email)
			.collect(Collectors.toCollection(LinkedHashSet::new));
		if (concerned.id == null || concerned.id != actor) {
			addresses.add(concerned.email);
		}
		return addresses;
	}

	/** {@code what} is our own wording; anything an Admin typed must go through {@link #oneLine} first. */
	void tell(User user, boolean concernsManagement, String what, Set<String> witnesses) {
		if (!concernsManagement) {
			return;
		}
		String did = what + " by " + users.findById(CurrentUser.get().userId()).map(ManagementAlerts::named).orElse("the system");
		notifier.send(NotificationKind.MANAGEMENT_ACCOUNT_CHANGED, "company", user.companyId, did, named(user),
				Recipients.ergo(Role.ERGO_MANAGEMENT).and(Recipients.users(Set.of(user.id))));
		String text = named(user) + ": " + did + ".";
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

			@Override
			public void afterCommit() {
				for (String address : witnesses) { // one failing address must not keep the others from hearing of it
					try {
						mailer.sendManagementAccountNotice(address, text);
					}
					catch (RuntimeException e) {
						log.error("Could not tell {} about a Management account change", address, e);
					}
				}
			}

		});
	}

	static String named(User user) {
		return oneLine(user.firstName + " " + user.lastName) + " (user no. " + user.id + ")";
	}

	/** Text with line breaks of its own (ASCII or Unicode), or invisible format characters, could write lines into the alert that look like ours. */
	static String oneLine(String text) {
		return text.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+", " ").strip();
	}

}
