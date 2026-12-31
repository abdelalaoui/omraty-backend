package com.omraty.backend.dto.request;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;

/**
 * Réactivation d'une proposition expirée (POST /admin/custom-offers/{id}/reactivate, voir
 * CustomOfferService.reactivate) : nouvelle date limite ; restoreNextInstallments reprogramme les
 * tranches suivantes annulées sans avoir été envoyées.
 */
public record ReactivateCustomOfferRequest(
        @NotNull(message = "La date limite est requise") LocalDateTime expiresAt,
        boolean restoreNextInstallments) {}
