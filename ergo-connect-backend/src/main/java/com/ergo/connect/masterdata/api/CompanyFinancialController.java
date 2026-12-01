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

import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialFileInfo;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialFileView;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialRequest;
import com.ergo.connect.masterdata.access.CompanyFinancialDtos.FinancialView;
import com.ergo.connect.masterdata.access.CompanyFinancialService;
import com.ergo.connect.masterdata.access.CompanyFinancialService.Download;

import jakarta.validation.Valid;

/**
 * A company's Financial tab (client items 14-21). Layer 1: Management and the roles that register companies. Layer 2, in
 * CompanyFinancialService: Management and the very person who registered this company.
 */
@RestController
@RequestMapping("/api/companies/{companyId}/financial")
@PreAuthorize("hasAnyRole('ERGO_MANAGEMENT', 'ERGO_ADMIN', 'ERGO_RFQ', 'ERGO_KAM')")
class CompanyFinancialController {

	private final CompanyFinancialService financial;

	CompanyFinancialController(CompanyFinancialService financial) {
		this.financial = financial;
	}

	@GetMapping
	FinancialView get(@PathVariable long companyId) {
		return financial.get(companyId);
	}

	@PutMapping
	FinancialView save(@PathVariable long companyId, @Valid @RequestBody FinancialRequest body) {
		return financial.save(companyId, body);
	}

	/** Multipart: an {@code info} JSON part and the {@code file}. */
	@PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	FinancialFileView addFile(@PathVariable long companyId, @Valid @RequestPart("info") FinancialFileInfo info,
			@RequestPart("file") MultipartFile file) throws IOException {
		return financial.addFile(companyId, info, file.getOriginalFilename(), file.getBytes());
	}

	@DeleteMapping("/files/{fileId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void removeFile(@PathVariable long companyId, @PathVariable long fileId) {
		financial.removeFile(companyId, fileId);
	}

	@GetMapping("/files/{fileId}/content")
	ResponseEntity<byte[]> content(@PathVariable long companyId, @PathVariable long fileId) {
		Download file = financial.download(companyId, fileId);
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType(file.info().contentType()))
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(file.info().fileName(), StandardCharsets.UTF_8).build().toString())
			.body(file.content());
	}

}
