package com.omraty.backend.controller;

import com.omraty.backend.dto.request.CreateCustomOfferRequest;
import com.omraty.backend.dto.request.CustomOfferInstallmentRequest;
import com.omraty.backend.dto.request.ReactivateCustomOfferRequest;
import com.omraty.backend.dto.request.UpdateCustomOfferRequest;
import com.omraty.backend.dto.response.AdminCustomOfferResponse;
import com.omraty.backend.dto.response.CustomOfferScheduleResponse;
import com.omraty.backend.entities.BookingPayment;
import com.omraty.backend.entities.CustomOffer;
import com.omraty.backend.entities.OmraPackage;
import com.omraty.backend.entities.User;
import com.omraty.backend.repository.AuthRepository;
import com.omraty.backend.repository.PackageRepository;
import com.omraty.backend.service.CustomOfferSchedule;
import com.omraty.backend.service.CustomOfferService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Propositions préparées pour un client après un échange sur WhatsApp (voir CustomOfferService).
 * Réservé aux comptes ROLE_ADMIN (préfixe /admin/**, voir SecurityConfig).
 */
@RestController
@RequestMapping("/admin/custom-offers")
public class AdminCustomOfferController {

    private final CustomOfferService customOfferService;
    private final AuthRepository authRepository;
    private final PackageRepository packageRepository;

    public AdminCustomOfferController(
            CustomOfferService customOfferService,
            AuthRepository authRepository,
            PackageRepository packageRepository) {
        this.customOfferService = customOfferService;
        this.authRepository = authRepository;
        this.packageRepository = packageRepository;
    }

    @GetMapping
    public ResponseEntity<List<AdminCustomOfferResponse>> listOffers() {
        List<CustomOffer> offers = customOfferService.listAll();
        // Valeur = User entier : Collectors.toMap refuse les valeurs null (voir
        // RoomService.getAllPurchases, même raison).
        Map<UUID, User> clients =
                authRepository
                        .findByIds(offers.stream().map(CustomOffer::userId).distinct().toList())
                        .stream()
                        .collect(Collectors.toMap(User::id, user -> user));
        Map<Long, CustomOfferSchedule> schedules = customOfferService.findSchedules(offers);
        return ResponseEntity.ok(
                offers.stream()
                        .map(
                                offer ->
                                        toResponse(
                                                offer,
                                                clients.get(offer.userId()),
                                                schedules.get(offer.id())))
                        .toList());
    }

    /**
     * Crée la proposition et envoie au client la notification qui ouvre son paiement ; les tranches
     * suivantes éventuelles sont programmées (voir CustomOfferService.create).
     */
    @PostMapping
    public ResponseEntity<AdminCustomOfferResponse> createOffer(
            @Valid @RequestBody CreateCustomOfferRequest request) {
        CustomOffer offer =
                customOfferService.create(
                        request.phone(),
                        request.title(),
                        request.description(),
                        request.amount(),
                        request.packageId(),
                        request.expiresAt(),
                        request.installments() == null
                                ? List.of()
                                : request.installments().stream()
                                        .map(
                                                installment ->
                                                        installment == null
                                                                ? null
                                                                : new CustomOfferService
                                                                        .ScheduledInstallment(
                                                                        installment.amount(),
                                                                        installment.sendAt(),
                                                                        installment.expiresAt()))
                                        .toList());
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(offer));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<AdminCustomOfferResponse> cancelOffer(@PathVariable long id) {
        return ResponseEntity.ok(toResponse(customOfferService.cancel(id)));
    }

    /**
     * Annule les tranches pas encore envoyées de l'échéancier de cette proposition (voir
     * CustomOfferService.cancelScheduledInstallments).
     */
    @PostMapping("/{id}/cancel-installments")
    public ResponseEntity<AdminCustomOfferResponse> cancelInstallments(@PathVariable long id) {
        customOfferService.cancelScheduledInstallments(id);
        return ResponseEntity.ok(toResponse(customOfferService.getById(id)));
    }

    /**
     * Remet en paiement une proposition expirée et renvoie la notification au client (voir
     * CustomOfferService.reactivate).
     */
    @PostMapping("/{id}/reactivate")
    public ResponseEntity<AdminCustomOfferResponse> reactivateOffer(
            @PathVariable long id, @Valid @RequestBody ReactivateCustomOfferRequest request) {
        return ResponseEntity.ok(
                toResponse(
                        customOfferService.reactivate(
                                id, request.expiresAt(), request.restoreNextInstallments())));
    }

    /** Nouvelle date limite d'une proposition envoyée mais pas encore payée. */
    @PatchMapping("/{id}")
    public ResponseEntity<AdminCustomOfferResponse> updateOffer(
            @PathVariable long id, @Valid @RequestBody UpdateCustomOfferRequest request) {
        return ResponseEntity.ok(
                toResponse(customOfferService.updateExpiresAt(id, request.expiresAt())));
    }

    /**
     * Modifie une tranche pas encore envoyée (montant, date d'envoi, date limite) de l'échéancier
     * de la proposition {id}.
     */
    @PutMapping("/{id}/installments/{sequence}")
    public ResponseEntity<AdminCustomOfferResponse> updateInstallment(
            @PathVariable long id,
            @PathVariable int sequence,
            @RequestBody CustomOfferInstallmentRequest request) {
        customOfferService.updateScheduledInstallment(
                id, sequence, request.amount(), request.sendAt(), request.expiresAt());
        return ResponseEntity.ok(toResponse(customOfferService.getById(id)));
    }

    private AdminCustomOfferResponse toResponse(CustomOffer offer) {
        return toResponse(
                offer,
                authRepository.findById(offer.userId()).orElse(null),
                customOfferService.findSchedule(offer).orElse(null));
    }

    private AdminCustomOfferResponse toResponse(
            CustomOffer offer, User client, CustomOfferSchedule schedule) {
        String packageLabel =
                offer.packageId() == null
                        ? null
                        : packageRepository
                                .findById(offer.packageId())
                                .map(OmraPackage::label)
                                .orElse(null);
        return new AdminCustomOfferResponse(
                offer.id(),
                offer.userId(),
                client == null ? null : client.phone(),
                offer.title(),
                offer.description(),
                offer.amount(),
                offer.packageId(),
                packageLabel,
                offer.expiresAt(),
                offer.status(),
                customOfferService.findPayment(offer).map(BookingPayment::status).orElse(null),
                offer.createdAt(),
                schedule == null || schedule.itemForOffer(offer.id()) == null
                        ? null
                        : schedule.itemForOffer(offer.id()).sequence(),
                CustomOfferScheduleResponse.from(schedule));
    }
}
