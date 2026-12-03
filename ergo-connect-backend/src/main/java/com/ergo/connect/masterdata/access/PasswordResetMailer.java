package com.ergo.connect.masterdata.access;

import java.time.Duration;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;

/**
 * Sends password-reset-related email (Phase 8f, ARCHITECTURE.md §8). No outbound email channel existed anywhere
 * in the app before this - {@code spring-boot-starter-mail}'s autoconfiguration only creates a {@code MailSender}
 * bean once {@code spring.mail.host} is set.
 *
 * <p><b>Security review finding, fixed</b>: the raw reset link (which contains a live, usable token) is only
 * ever logged under the {@code dev} profile, where no real SMTP exists and a developer needs some way to grab
 * the link - the same console-log convention {@code DevDataSeeder}/{@code AdminBootstrapRunner} already use.
 * Everywhere else (prod, test, or any other profile) a missing {@code MailSender} logs a generic failure with
 * no token, and {@link RequireMailInProd} fails prod startup outright if it's unconfigured there - so this
 * fallback should never actually run in a real deployment.
 */
@Component
class PasswordResetMailer {

	private static final Logger log = LoggerFactory.getLogger(PasswordResetMailer.class);

	private final Optional<MailSender> mailSender;

	private final String fromAddress;

	private final Environment env;

	PasswordResetMailer(Optional<MailSender> mailSender,
			@Value("${ergo.mail.from:no-reply@ergo-connect.local}") String fromAddress, Environment env) {
		this.mailSender = mailSender;
		this.fromAddress = fromAddress;
		this.env = env;
	}

	void sendResetLink(String toEmail, String resetLink, Duration ttl) {
		if (mailSender.isEmpty()) {
			logUnsent(toEmail, "password reset link", resetLink);
			return;
		}
		send(toEmail, "Reset your ERGO Connect password", """
				We received a request to reset your ERGO Connect password.

				%s

				This link expires in %d minutes. If you didn't request this, you can ignore this email.""".formatted(resetLink,
				ttl.toMinutes()));
	}

	/** The second-factor login code (Phase 8g, SRS §12.4.1 "optional two-factor authentication"). */
	void sendLoginCode(String toEmail, String code, Duration ttl) {
		if (mailSender.isEmpty()) {
			logUnsent(toEmail, "login code", code);
			return;
		}
		send(toEmail, "Your ERGO Connect login code", """
				Your ERGO Connect login code is:

				%s

				This code expires in %d minutes. If you didn't try to sign in, you can ignore this email.""".formatted(code,
				ttl.toMinutes()));
	}

	/** Only when ergo.security.admin-2fa-required is false: the emailed code used to make every admin sign-in visible in
	 * the inbox, so each one is announced instead (best effort: a failed send never blocks the login). */
	void sendAdminSignInNotice(String toEmail, String ip) {
		if (mailSender.isEmpty()) {
			log.warn("No MailSender configured - could not notify {} of an admin sign-in from {}", toEmail, ip);
			return;
		}
		send(toEmail, "ERGO Connect admin sign-in", """
				Your ERGO Connect ERGO Admin account just signed in with the password alone (no login code) from %s.

				If this wasn't you, change the password immediately and contact your ERGO Connect administrator.""".formatted(ip));
	}

	/** Phase 8g security review finding M2: the owner should hear about this even though, unlike a password
	 * change, nothing else about their session changes to tip them off. */
	void sendTwoFactorDisabledNotice(String toEmail) {
		if (mailSender.isEmpty()) {
			log.warn("No MailSender configured - could not notify {} that two-factor authentication was turned off",
					toEmail);
			return;
		}
		send(toEmail, "Two-factor authentication was turned off on your ERGO Connect account", """
				Two-factor authentication was just turned off on your ERGO Connect account.

				If this wasn't you, contact your ERGO Connect administrator immediately.""");
	}

	/** Security review finding (M3): the account owner should hear about this from somewhere other than being
	 * signed out everywhere at once. */
	void sendPasswordChangedNotice(String toEmail) {
		if (mailSender.isEmpty()) {
			log.warn("No MailSender configured - could not notify {} that their password changed", toEmail);
			return;
		}
		// wording stays accurate for both callers - changePassword() keeps the current session, resetPassword()
		// signs out every device - so this doesn't claim either one specifically
		send(toEmail, "Your ERGO Connect password was changed", """
				Your ERGO Connect password was just changed.

				If this wasn't you, contact your ERGO Connect administrator immediately.""");
	}

	/** An ERGO Admin changed an account that has, gets or loses the ERGO Management role (ARCHITECTURE.md §8, 2026-12-01). */
	void sendManagementAccountNotice(String toEmail, String what) {
		if (mailSender.isEmpty()) {
			log.warn("No MailSender configured - could not notify {}: {}", toEmail, what);
			return;
		}
		send(toEmail, "A Management account was changed or viewed in ERGO Connect", """
				%s

				Everybody in ERGO Management is told about this. If it was not expected, ask the ERGO Admin named above.""".formatted(what));
	}

	private void logUnsent(String toEmail, String label, String value) {
		if (env.matchesProfiles("dev")) {
			log.warn("No spring.mail.host configured - {} for {}: {}", label, toEmail, value);
		}
		else {
			log.error("No MailSender configured - could not deliver {} to {}", label, toEmail);
		}
	}

	private void send(String toEmail, String subject, String text) {
		SimpleMailMessage message = new SimpleMailMessage();
		message.setFrom(fromAddress);
		message.setTo(toEmail);
		message.setSubject(subject);
		message.setText(text);
		try {
			mailSender.get().send(message);
		}
		catch (MailException e) {
			// the caller's response is already the same generic message either way - nothing to leak by failing
			// quietly, but a delivery failure here means the user simply never gets the email, so it's logged
			log.error("Failed to send email to {}: {}", toEmail, e.toString());
		}
	}

}
