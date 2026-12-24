package com.omraty.backend.dto.request;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Tranche suivante d'une proposition (voir CreateCustomOfferRequest.installments) : montant, date
 * d'envoi au client et date limite de paiement, validés par CustomOfferService.create.
 */
public record CustomOfferInstallmentRequest(
        BigDecimal amount, LocalDateTime sendAt, LocalDateTime expiresAt) {}
