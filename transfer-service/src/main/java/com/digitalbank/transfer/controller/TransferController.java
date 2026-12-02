package com.digitalbank.transfer.controller;

import com.digitalbank.transfer.dto.CreateTransferRequest;
import com.digitalbank.transfer.dto.PageResponse;
import com.digitalbank.transfer.dto.TransferResponse;
import com.digitalbank.transfer.service.TransferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/transfers")
@Tag(name = "Transfers")
@PreAuthorize("hasAnyRole('CUSTOMER', 'TELLER', 'ADMIN')")
public class TransferController {

    private final TransferService transferService;

    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    @Operation(summary = "Start a transfer",
            description = "Returns 202 with status PENDING; poll GET /transfers/{id} for the outcome. "
                    + "Customers can transfer only from their own accounts.")
    public ResponseEntity<TransferResponse> create(
            @Valid @RequestBody CreateTransferRequest request,
            @Parameter(description = "Client-generated key; a retry with the same key returns the original transfer")
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            Authentication authentication) {
        String key = IdempotencyKeys.validate(idempotencyKey);
        TransferService.Result result = transferService.create(request, authentication, key);
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/transfers/" + result.transfer().getId()))
                .header("Idempotent-Replayed", String.valueOf(result.replayed()))
                .body(TransferResponse.from(result.transfer()));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a transfer and its saga status")
    public TransferResponse get(@PathVariable UUID id, Authentication authentication) {
        return TransferResponse.from(transferService.get(id, authentication));
    }

    @GetMapping
    @Operation(summary = "List transfers", description = "Customers see their own transfers, staff see all")
    public PageResponse<TransferResponse> list(@RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size,
                                               Authentication authentication) {
        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100));
        return PageResponse.from(transferService.list(authentication, pageable), TransferResponse::from);
    }
}
