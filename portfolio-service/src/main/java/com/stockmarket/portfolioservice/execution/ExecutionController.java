package com.stockmarket.portfolioservice.execution;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ruta INTERNA del contrato Order → Portfolio. Solo la llama Order con un token de servicio con el scope
 * {@code portfolio:write} (ver SecurityConfig). El gateway no debe exponer {@code /internal/**}.
 */
@RestController
@RequestMapping(path = "/internal/v1/portfolio", produces = MediaType.APPLICATION_JSON_VALUE)
public class ExecutionController {

    private final ExecutionService service;

    public ExecutionController(ExecutionService service) {
        this.service = service;
    }

    /** 201 si se aplicó; 200 si el {@code orderId} ya estaba registrado (reintento: no se aplica dos veces). */
    @PostMapping(path = "/executions", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ExecutionResponse> register(@Valid @RequestBody ExecutionRequest request) {
        ExecutionService.Result result = service.register(request);
        return ResponseEntity.status(result.applied() ? HttpStatus.CREATED : HttpStatus.OK).body(result.response());
    }
}
