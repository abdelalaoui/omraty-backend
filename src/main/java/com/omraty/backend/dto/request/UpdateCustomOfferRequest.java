package com.omraty.backend.dto.request;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;

/**
 * Nouvelle date limite d'une proposition pas encore payée (PATCH /admin/custom-offers/{id}, voir
 * CustomOfferService.updateExpiresAt).
 */
public record UpdateCustomOfferRequest(
        @NotNull(message = "La date limite est requise") LocalDateTime expiresAt) {}
