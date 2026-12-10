package com.hakeem.assets;

import jakarta.validation.Valid;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.client.ResourceAccessException;

@RestController
@RequestMapping("/api/assets")
public class AssetController {

    private final AssetRepository repository;
    private final EmployeeClient employeeClient;

    public AssetController(AssetRepository repository, EmployeeClient employeeClient) {
        this.repository = repository;
        this.employeeClient = employeeClient;
    }

    @GetMapping
    public List<Asset> listAll() {
        return repository.findAll(Sort.by("assetTag"));
    }

    @PostMapping
    public Asset create(@Valid @RequestBody Asset asset) {
        asset.setId(null); // ignore any ID the client sends (mass-assignment guard)
        if (asset.getEmployeeId() != null && !employeeClient.exists(asset.getEmployeeId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Employee not found");
        }
        return repository.save(asset);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        if (!repository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Asset not found");
        }
        repository.deleteById(id);
    }
    
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail duplicateTag() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Asset tag already exists");
    }

    @ExceptionHandler(ResourceAccessException.class)
    public ProblemDetail employeesUnavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Employee service unavailable");
    }
}