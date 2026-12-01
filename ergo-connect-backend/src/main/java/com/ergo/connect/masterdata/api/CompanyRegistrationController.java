package com.ergo.connect.masterdata.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.FileInfo;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.FileView;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.RegistrationRequest;
import com.ergo.connect.masterdata.access.CompanyRegistrationDtos.RegistrationView;
import com.ergo.connect.masterdata.access.CompanyRegistrationService;
import com.ergo.connect.masterdata.access.CompanyRegistrationService.Download;

import jakarta.validation.Valid;

/**
 * A company's Process, Quality and Compliance tabs (client items 22-40). ERGO roles only (layer 1); which companies and
 * when they may be changed is decided in CompanyRegistrationService (layer 2).
 */
@RestController
@RequestMapping("/api/companies/{companyId}/registration")
class CompanyRegistrationController {

	private static final String VIEWERS = "hasAnyRole('ERGO_ADMIN', 'ERGO_MANAGEMENT', 'ERGO_RFQ', 'ERGO_KAM', 'ERGO_QUALITY')";

	private static final String EDITORS = "hasAnyRole('ERGO_ADMIN', 'ERGO_RFQ', 'ERGO_KAM')";

	private final CompanyRegistrationService registration;

	CompanyRegistrationController(CompanyRegistrationService registration) {
		this.registration = registration;
	}

	@GetMapping
	@PreAuthorize(VIEWERS)
	RegistrationView get(@PathVariable long companyId) {
		return registration.get(companyId);
	}

	@PutMapping
	@PreAuthorize(EDITORS)
	RegistrationView save(@PathVariable long companyId, @Valid @RequestBody RegistrationRequest body) {
		return registration.save(companyId, body);
	}

	/** Multipart: an {@code info} JSON part and the {@code file}. */
	@PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize(EDITORS)
	@ResponseStatus(HttpStatus.CREATED)
	FileView addFile(@PathVariable long companyId, @Valid @RequestPart("info") FileInfo info,
			@RequestPart("file") MultipartFile file) throws IOException {
		return registration.addFile(companyId, info, file.getOriginalFilename(), file.getBytes());
	}

	@DeleteMapping("/files/{fileId}")
	@PreAuthorize(EDITORS)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void removeFile(@PathVariable long companyId, @PathVariable long fileId) {
		registration.removeFile(companyId, fileId);
	}

	@GetMapping("/files/{fileId}/content")
	@PreAuthorize(VIEWERS)
	ResponseEntity<byte[]> content(@PathVariable long companyId, @PathVariable long fileId) {
		Download file = registration.download(companyId, fileId);
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(file.info().contentType()))
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(file.info().fileName(), StandardCharsets.UTF_8).build().toString())
			.body(file.content());
	}

}
