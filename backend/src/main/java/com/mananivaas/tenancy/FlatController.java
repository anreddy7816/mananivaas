package com.mananivaas.tenancy;

import java.util.List;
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

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.tenancy.FlatService.BlockRequest;
import com.mananivaas.tenancy.FlatService.BlockResponse;
import com.mananivaas.tenancy.FlatService.CreateFlatRequest;
import com.mananivaas.tenancy.FlatService.FlatDetailResponse;
import com.mananivaas.tenancy.FlatService.FlatResponse;
import com.mananivaas.tenancy.FlatService.UpdateFlatRequest;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Flats")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class FlatController {
    private final FlatService service;

    public FlatController(FlatService service) {
        this.service = service;
    }

    @Operation(summary = "List blocks")
    @ApiPermission(Permission.FLATS_READ_OWN)
    @GetMapping("/blocks")
    public List<BlockResponse> blocks(@PathVariable UUID apartmentId) {
        return service.listBlocks(apartmentId);
    }

    @Operation(summary = "Create a block")
    @ApiPermission(Permission.FLATS_WRITE)
    @PostMapping("/blocks")
    @ResponseStatus(HttpStatus.CREATED)
    public BlockResponse createBlock(@PathVariable UUID apartmentId, @Valid @RequestBody BlockRequest req) {
        return service.createBlock(apartmentId, req);
    }

    @Operation(summary = "List flats",
            description = "Residents see their own flats only. Sort keys: `flatCode`, `createdAt` (`key,asc` or `key,desc`); "
                    + "default flat code.")
    @ApiPermission(Permission.FLATS_READ_OWN)
    @GetMapping("/flats")
    public PageResponse<FlatResponse> flats(@PathVariable UUID apartmentId,
                                            @RequestParam(required = false) UUID blockId,
                                            @RequestParam(required = false) Boolean active,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(required = false) Integer page,
                                            @RequestParam(required = false) Integer size,
                                            @RequestParam(required = false) String sort) {
        return service.list(apartmentId, blockId, active, q, page, size, sort);
    }

    @Operation(summary = "Get a flat",
            description = "Residents: own flats only.")
    @ApiPermission(Permission.FLATS_READ_OWN)
    @GetMapping("/flats/{flatId}")
    public FlatDetailResponse flat(@PathVariable UUID apartmentId, @PathVariable UUID flatId) {
        return service.get(apartmentId, flatId);
    }

    @Operation(summary = "Create a flat")
    @ApiPermission(Permission.FLATS_WRITE)
    @PostMapping("/flats")
    @ResponseStatus(HttpStatus.CREATED)
    public FlatResponse create(@PathVariable UUID apartmentId, @Valid @RequestBody CreateFlatRequest req) {
        return service.create(apartmentId, req);
    }

    @Operation(summary = "Update a flat")
    @ApiPermission(Permission.FLATS_WRITE)
    @PatchMapping("/flats/{flatId}")
    public FlatResponse update(@PathVariable UUID apartmentId, @PathVariable UUID flatId, @Valid @RequestBody UpdateFlatRequest req) {
        return service.update(apartmentId, flatId, req);
    }
}
