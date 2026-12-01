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

/** The Process, Quality and Compliance tabs (client items 22-40). ERGO-internal. */
public final class CompanyRegistrationDtos {

	private CompanyRegistrationDtos() {
	}

	public record Coating(@NotNull Long coatingId, @NotNull Boolean outsourced) {
	}

	public record Factory(@Size(max = 200) String name, @NotInvisiblyBlank @Size(max = 500) String address,
			@NotInvisiblyBlank @Size(max = 100) String city, @NotInvisiblyBlank @Size(max = 100) String country) {
	}

	public record Machine(@NotInvisiblyBlank @Size(max = 200) String machine, @Size(max = 200) String make,
			@Size(max = 200) String capacity, @NotNull @Min(1) @Max(100_000) Integer quantity) {
	}

	/**
	 * Everything on the three tabs except the files. What does not apply to the company's type is not stored. The
	 * {@code no...} flags are the explicit "none / not available" answer (decision D3).
	 */
	public record Details(@NotNull @Size(max = 200) List<@NotNull Long> processIds,
			@NotNull @Size(max = 200) List<@NotNull Long> subcontractedProcessIds, @NotNull Boolean noSubcontracting,
			@NotNull @Size(max = 200) List<@NotNull Long> materialIds,
			@NotNull @Size(max = 200) List<@NotNull @Valid Coating> coatings,
			@NotNull @Size(max = 50) List<@NotNull @Valid Factory> factories,
			@NotNull @Size(max = 500) List<@NotNull @Valid Machine> machines, @Min(1) @Max(4) Integer shiftsPerDay,
			@Size(max = 200) String spareCapacity, @Size(max = 200) String partSizeRange,
			@Size(max = 200) String partWeightRange, @Size(max = 1000) String productsBought,
			@Size(max = 200) String yearlyVolume, @NotNull Boolean noCertificates,
			@Size(max = 2000) String inspectionEquipment,
			@NotNull @Size(max = 5) List<@NotNull @Min(1) @Max(5) Integer> ppapLevels, @NotNull Boolean noPpap,
			@Min(0) @Max(1_000_000) Integer rejectionPpm,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal onTimePercent,
			@NotNull Boolean noQualityFigures, Boolean msme, @Size(max = 50) String msmeNumber,
			@Size(max = 50) String iecCode) {
	}

	/** {@code version} is the one the caller read: a save made on an older state is refused. */
	public record RegistrationRequest(@NotNull Long version, @NotNull @Valid Details details) {
	}

	public enum FileKind {

		CERTIFICATE(false), MACHINE_LIST(true), QUALITY_MANUAL(false), REGISTRATION_CERTIFICATE(false), NDA(false),
		ENVIRONMENTAL_DECLARATION(true), CODE_OF_CONDUCT(true);

		final boolean supplierOnly;

		FileKind(boolean supplierOnly) {
			this.supplierOnly = supplierOnly;
		}

	}

	/** A certificate needs its type, number, issuer and validity; an NDA the date it was signed. */
	public record FileInfo(@NotNull FileKind kind, Long certificateTypeId, @Size(max = 100) String certificateNo,
			@Size(max = 200) String issuedBy, LocalDate validUntil, LocalDate signedOn) {
	}

	public record FileView(long id, FileKind kind, String fileName, long size, String certificateType, String certificateNo,
			String issuedBy, LocalDate validUntil, boolean expired, LocalDate signedOn, String addedBy, Instant addedAt) {
	}

	/** Names of every chosen entry, retired ones included: the option lists hold active entries only. */
	public record Names(Map<Long, String> processes, Map<Long, String> materials, Map<Long, String> coatings) {
	}

	/** {@code editable}: whether the caller may change it now, by the same check that enforces it. */
	public record RegistrationView(long version, boolean editable, Details details, Names names, List<FileView> files) {
	}

}
