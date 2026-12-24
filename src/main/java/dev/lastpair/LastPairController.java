package dev.lastpair;

import java.net.URI;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import dev.lastpair.inventory.InventoryService;
import dev.lastpair.inventory.InventoryService.Drop;
import dev.lastpair.inventory.InventoryService.Receipt;
import dev.lastpair.simulation.SimulationService;
import dev.lastpair.simulation.SimulationService.Report;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class LastPairController {
    private final InventoryService inventory;
    private final SimulationService simulations;

    public LastPairController(InventoryService inventory, SimulationService simulations) {
        this.inventory = inventory;
        this.simulations = simulations;
    }

    @PostMapping("/drops")
    ResponseEntity<Drop> open(@RequestParam(defaultValue = "1") int stock) {
        Drop drop = inventory.openDrop(stock);
        return ResponseEntity.created(URI.create("/api/drops/" + drop.id())).body(drop);
    }

    @GetMapping("/drops/{id}")
    Drop find(@PathVariable UUID id) {
        return inventory.find(id);
    }

    @PutMapping("/drops/{id}/reservations/{buyerId}")
    ResponseEntity<Receipt> reserve(@PathVariable UUID id, @PathVariable UUID buyerId) {
        Receipt receipt = inventory.reserve(id, buyerId);
        return switch (receipt.outcome()) {
            case RESERVED -> ResponseEntity.ok(receipt);
            case SOLD_OUT -> ResponseEntity.status(HttpStatus.CONFLICT).body(receipt);
            case EXPIRED, CANCELLED -> ResponseEntity.status(HttpStatus.GONE).body(receipt);
        };
    }

    @DeleteMapping("/drops/{id}/reservations/{buyerId}")
    ResponseEntity<Receipt> cancel(@PathVariable UUID id, @PathVariable UUID buyerId) {
        Receipt receipt = inventory.cancel(id, buyerId);
        return receipt.outcome() == InventoryService.Outcome.EXPIRED
                ? ResponseEntity.status(HttpStatus.GONE).body(receipt)
                : ResponseEntity.ok(receipt);
    }

    @PostMapping("/simulations")
    Report simulate(@RequestParam int buyers, @RequestParam(defaultValue = "1") int stock)
            throws InterruptedException, ExecutionException {
        return simulations.run(buyers, stock);
    }

    @ExceptionHandler(InventoryService.UnknownDrop.class)
    ProblemDetail missing() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Drop not found");
    }

    @ExceptionHandler(InventoryService.UnknownReservation.class)
    ProblemDetail missingReservation() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Reservation not found");
    }

    @ExceptionHandler(InventoryService.InvalidStock.class)
    ProblemDetail invalidStock() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Choose between 1 and " + InventoryService.MAX_STOCK + " pairs.");
    }

    @ExceptionHandler(SimulationService.InvalidSize.class)
    ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                "Choose between 2 and " + SimulationService.MAX_BUYERS + " buyers.");
    }

    @ExceptionHandler(SimulationService.Busy.class)
    ProblemDetail busy() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                "Another simulation is running. Please wait and retry.");
    }
}
