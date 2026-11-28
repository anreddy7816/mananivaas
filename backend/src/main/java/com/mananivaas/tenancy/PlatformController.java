package com.mananivaas.tenancy;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.web.PageResponse;
import com.mananivaas.tenancy.PlatformService.CreateApartmentRequest;
import com.mananivaas.tenancy.PlatformService.PlatformApartmentResponse;
import com.mananivaas.tenancy.PlatformService.StatusRequest;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/platform/apartments")
public class PlatformController {
    private final PlatformService service;

    public PlatformController(PlatformService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<PlatformApartmentResponse> list(@RequestParam(required = false) Integer page,
                                                        @RequestParam(required = false) Integer size,
                                                        @RequestParam(required = false) String sort) {
        return service.list(page, size, sort);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PlatformApartmentResponse create(@Valid @RequestBody CreateApartmentRequest req) {
        return service.create(req);
    }

    @PatchMapping("/{id}/status")
    public PlatformApartmentResponse status(@PathVariable UUID id, @Valid @RequestBody StatusRequest req) {
        return service.changeStatus(id, req);
    }
}
