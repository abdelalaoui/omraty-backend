package com.omraty.backend.service;

import com.omraty.backend.entities.CustomOffer;
import com.omraty.backend.entities.CustomOfferInstallment;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Échéancier d'une proposition payée en plusieurs tranches (voir CustomOfferService, migration V76)
 * : total, déjà payé, reste à payer et le détail de chaque tranche. rootOfferId : proposition de la
 * tranche 1.
 */
public record CustomOfferSchedule(
        long rootOfferId,
        BigDecimal totalAmount,
        BigDecimal paidAmount,
        BigDecimal remainingAmount,
        List<Item> items) {

    /** Nombre de tranches de l'échéancier. */
    public int count() {
        return items.size();
    }

    /** Tranche portée par cette proposition, si elle a déjà été envoyée. */
    public Item itemForOffer(long offerId) {
        return items.stream()
                .filter(item -> item.offerId() != null && item.offerId() == offerId)
                .findFirst()
                .orElse(null);
    }

    /**
     * Échéancier calculé à partir de ses tranches (par numéro) et de leurs propositions : une
     * tranche compte comme payée quand sa proposition est PAID.
     */
    public static CustomOfferSchedule build(
            long rootOfferId, List<CustomOfferInstallment> plan, Map<Long, CustomOffer> offers) {
        List<Item> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal paid = BigDecimal.ZERO;
        for (CustomOfferInstallment installment : plan) {
            CustomOffer offer =
                    installment.customOfferId() == null
                            ? null
                            : offers.get(installment.customOfferId());
            CustomOfferSchedule.State state =
                    switch (installment.status()) {
                        case SCHEDULED -> State.SCHEDULED;
                        case CANCELLED -> State.CANCELLED;
                        case SENT -> offer == null
                                ? State.CANCELLED
                                : switch (offer.status()) {
                                    case PENDING -> State.PENDING;
                                    case PAID -> State.PAID;
                                    case EXPIRED -> State.EXPIRED;
                                    case CANCELLED -> State.CANCELLED;
                                };
                    };
            total = total.add(installment.amount());
            if (state == State.PAID) {
                paid = paid.add(installment.amount());
            }
            items.add(
                    new Item(
                            installment.sequence(),
                            installment.amount(),
                            offer != null ? offer.createdAt() : installment.sendAt(),
                            offer != null ? offer.expiresAt() : installment.expiresAt(),
                            installment.customOfferId(),
                            state));
        }
        return new CustomOfferSchedule(rootOfferId, total, paid, total.subtract(paid), items);
    }

    /**
     * Une tranche. sendAt/expiresAt : date d'envoi et date limite (pour la tranche 1, celles de la
     * proposition elle-même ; pour une tranche envoyée, la date limite réelle de sa proposition).
     * offerId : proposition de la tranche, null tant qu'elle n'est pas envoyée.
     */
    public record Item(
            int sequence,
            BigDecimal amount,
            LocalDateTime sendAt,
            LocalDateTime expiresAt,
            Long offerId,
            State state) {}

    public enum State {
        /** Programmée, pas encore envoyée au client. */
        SCHEDULED,
        /** Envoyée, en attente de paiement. */
        PENDING,
        PAID,
        /** Envoyée mais pas payée avant sa date limite. */
        EXPIRED,
        /** Annulée (ou jamais envoyée parce que l'échéancier s'est arrêté). */
        CANCELLED
    }
}
