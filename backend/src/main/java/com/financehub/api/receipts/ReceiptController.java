package com.financehub.api.receipts;

import com.financehub.application.receipts.ReceiptCommitter;
import com.financehub.application.receipts.ReceiptJobExpiredException;
import com.financehub.application.receipts.ReceiptJobService;
import com.financehub.application.receipts.ReceiptPatchService;
import com.financehub.domain.receipts.ReceiptJob;
import com.financehub.domain.receipts.ReceiptJobStatus;
import com.financehub.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/receipts")
public class ReceiptController {

    private final ReceiptJobService service;
    private final ReceiptPatchService patchService;
    private final ReceiptCommitter committer;

    public ReceiptController(ReceiptJobService service,
                             ReceiptPatchService patchService,
                             ReceiptCommitter committer) {
        this.service = service;
        this.patchService = patchService;
        this.committer = committer;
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
        if (job.getStatus() == ReceiptJobStatus.EXPIRED) {
            throw new ReceiptJobExpiredException(jobId);
        }
        return service.toDto(job, service.getItems(job.getId()));
    }

    @PatchMapping("/{jobId}/items/{itemId}")
    public Map<String, Object> patchItem(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long jobId,
            @PathVariable Long itemId,
            @RequestBody ReceiptDtos.PatchReceiptItemRequest body) {
        ReceiptPatchService.PatchResult result = patchService.patch(user.id(), jobId, itemId, body);
        return Map.of(
                "job", service.toDto(result.job(), service.getItems(result.job().getId())),
                "item", service.toItemDto(result.item())
        );
    }

    @PostMapping("/{jobId}/commit")
    public ReceiptDtos.CommitReceiptJobResponse commit(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long jobId,
            @RequestBody(required = false) ReceiptDtos.CommitReceiptJobRequest body) {
        List<Long> ids = body == null ? null : body.itemIds();
        return committer.commit(user.id(), jobId, ids);
    }

    @PostMapping("/{jobId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long jobId) {
        committer.cancel(user.id(), jobId);
    }
}
