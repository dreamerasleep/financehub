package com.financehub.api.receipts;

import com.financehub.application.receipts.ReceiptJobService;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/receipts")
public class ReceiptController {

    private final ReceiptJobService service;

    public ReceiptController(ReceiptJobService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<ReceiptDtos.ReceiptJobResponse> upload(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam("files") List<MultipartFile> files) {
        ReceiptJob job = service.upload(user.id(), files);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(service.toDto(job, service.getItems(job.getId())));
    }

    @GetMapping
    public List<ReceiptDtos.ReceiptJobResponse> listRecent(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return service.listRecent(user.id()).stream()
                .map(j -> service.toDto(j, List.of()))
                .toList();
    }

    @GetMapping("/{jobId}")
    public ReceiptDtos.ReceiptJobResponse getJob(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long jobId) {
        ReceiptJob job = service.getJob(user.id(), jobId);
        return service.toDto(job, service.getItems(job.getId()));
    }
}
