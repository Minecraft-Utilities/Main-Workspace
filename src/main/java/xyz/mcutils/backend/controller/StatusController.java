package xyz.mcutils.backend.controller;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import xyz.mcutils.backend.model.dto.response.MojangStatusResponse;
import xyz.mcutils.backend.model.dto.response.ServiceHistoryResponse;
import xyz.mcutils.backend.service.MojangStatusService;

@RestController
@RequestMapping(value = "/status")
@Tag(name = "Status Controller", description = "The Status Controller is used to get the current status and history of Mojang's services.")
public class StatusController {

    private final MojangStatusService mojangStatusService;

    public StatusController(MojangStatusService mojangStatusService) {
        this.mojangStatusService = mojangStatusService;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MojangStatusResponse> getStatus() {
        return ResponseEntity.ok().body(this.mojangStatusService.getStatus());
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ServiceHistoryResponse> getHistory(@Parameter(description = "The id of the service", example = "session") @PathVariable String id) {
        return ResponseEntity.ok().body(this.mojangStatusService.getHistory(id));
    }
}
