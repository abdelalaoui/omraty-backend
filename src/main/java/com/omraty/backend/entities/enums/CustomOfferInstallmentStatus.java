package com.omraty.backend.entities.enums;

/** État d'une tranche de proposition (voir CustomOfferInstallment, migration V76). */
public enum CustomOfferInstallmentStatus {
    /** Pas encore envoyée : attend sa date d'envoi et le paiement de la tranche précédente. */
    SCHEDULED,
    /** Envoyée au client : sa proposition (customOfferId) porte désormais son état de paiement. */
    SENT,
    /** Ne sera pas envoyée : échéancier annulé, ou tranche précédente expirée ou annulée. */
    CANCELLED
}
