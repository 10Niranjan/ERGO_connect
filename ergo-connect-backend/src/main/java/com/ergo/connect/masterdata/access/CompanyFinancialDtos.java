package com.ergo.connect.masterdata.access;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.ergo.connect.common.validation.NotInvisiblyBlank;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The Financial tab (client items 14-21): for ERGO Management and the person who registered the company only. */
public final class CompanyFinancialDtos {

	/** Beside @Digits, whose own arithmetic overflows on an exponent such as 1E+2147483647 and lets it pass. */
	private static final String MAX_AMOUNT = "9999999999999.99";

	private CompanyFinancialDtos() {
	}

	/** Recorded only (question 22). */
	public enum BusinessModel {
		BUY_AND_RESELL, COMMISSION, SERVICE_FEE, MIX
	}

	public record Turnover(@NotNull Integer year,
			@NotNull @DecimalMin("0") @DecimalMax(MAX_AMOUNT) @Digits(integer = 13, fraction = 2) BigDecimal amount, @NotNull Long currencyId) {
	}

	public record MainCustomer(@NotInvisiblyBlank @Size(max = 200) String name,
			@NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("100") @Digits(integer = 3,
					fraction = 2) BigDecimal sharePercent) {
	}

	/** Everything on the tab except the files. What does not apply to the company's type is not stored. */
	public record Details(@NotNull @Size(max = 3) List<@NotNull @Valid Turnover> turnover, Long paymentTermId,
			@DecimalMin("0") @DecimalMax(MAX_AMOUNT) @Digits(integer = 13, fraction = 2) BigDecimal creditLimit, Long creditCurrencyId,
			@Min(1) @Max(365) Integer creditDays, BusinessModel businessModel,
			@NotNull @Size(max = 50) List<@NotNull @Valid MainCustomer> mainCustomers, Boolean insured,
			@Size(max = 200) String insurer,
			@DecimalMin(value = "0", inclusive = false) @DecimalMax(MAX_AMOUNT) @Digits(integer = 13,
					fraction = 2) BigDecimal insuranceCover,
			Long insuranceCurrencyId, LocalDate insuranceValidUntil) {
	}

	/** {@code version} is the one the caller read: a save made on an older state is refused. */
	public record FinancialRequest(@NotNull Long version, @NotNull @Valid Details details) {
	}

	public enum FinancialFileKind {
		FINANCIAL_STATEMENT, CREDIT_REPORT
	}

	public record FinancialFileInfo(@NotNull FinancialFileKind kind) {
	}

	public record FinancialFileView(long id, FinancialFileKind kind, String fileName, long size, String addedBy,
			Instant addedAt) {
	}

	/** {@code editable}: whether the caller may change it now, by the same check that enforces it. */
	public record FinancialView(long version, boolean editable, Details details, Map<Long, String> currencies,
			String paymentTermName, List<FinancialFileView> files) {
	}

}
