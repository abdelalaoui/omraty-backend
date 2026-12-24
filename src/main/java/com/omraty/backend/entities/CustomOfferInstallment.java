package com.omraty.backend.entities;

import com.omraty.backend.entities.enums.CustomOfferInstallmentStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Une tranche d'une proposition payée en plusieurs fois (voir migration V76, CustomOfferService).
 * rootOfferId : proposition de la tranche 1. sendAt/expiresAt : null pour la tranche 1 (c'est la
 * proposition elle-même) ; pour les suivantes, date d'envoi au client et date limite de paiement.
 * customOfferId : proposition créée à l'envoi, null tant que la tranche est programmée.
 */
public record CustomOfferInstallment(
        long id,
        long rootOfferId,
        int sequence,
        BigDecimal amount,
        LocalDateTime sendAt,
        LocalDateTime expiresAt,
        CustomOfferInstallmentStatus status,
        Long customOfferId) {}
