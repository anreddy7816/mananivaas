package com.mananivaas.cashbook;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.cashbook.CashbookService.AccountResponse;
import com.mananivaas.cashbook.CashbookService.CreateAccountRequest;
import com.mananivaas.cashbook.CashbookService.EntryResponse;
import com.mananivaas.cashbook.CashbookService.TransferRequest;
import com.mananivaas.cashbook.CashbookService.TransferResponse;
import com.mananivaas.common.web.PageResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/accounts")
public class AccountController {
    private final CashbookService service;

    public AccountController(CashbookService service) {
        this.service = service;
    }

    @GetMapping
    public List<AccountResponse> list(@PathVariable UUID apartmentId) {
        return service.list(apartmentId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse create(@PathVariable UUID apartmentId, @Valid @RequestBody CreateAccountRequest req) {
        return service.create(apartmentId, req);
    }

    @PostMapping("/transfers")
    @ResponseStatus(HttpStatus.CREATED)
    public TransferResponse transfer(@PathVariable UUID apartmentId, @Valid @RequestBody TransferRequest req) {
        return service.transfer(apartmentId, req);
    }

    @GetMapping("/{accountId}/entries")
    public PageResponse<EntryResponse> entries(@PathVariable UUID apartmentId, @PathVariable UUID accountId,
                                               @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer size) {
        return service.entries(apartmentId, accountId, page, size);
    }
}
