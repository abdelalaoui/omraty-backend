package com.omraty.backend.dto.response;

import com.omraty.backend.service.CustomOfferSchedule;
import java.math.BigDecimal;
import java.util.List;

/**
 * Échéancier d'une proposition payée en plusieurs tranches (voir CustomOfferSchedule) : total,
 * payé, reste à payer et chaque tranche.
 */
public record CustomOfferScheduleResponse(
        long rootOfferId,
        BigDecimal totalAmount,
        BigDecimal paidAmount,
        BigDecimal remainingAmount,
        List<CustomOfferSchedule.Item> items) {

    public static CustomOfferScheduleResponse from(CustomOfferSchedule schedule) {
        return schedule == null
                ? null
                : new CustomOfferScheduleResponse(
                        schedule.rootOfferId(),
                        schedule.totalAmount(),
                        schedule.paidAmount(),
                        schedule.remainingAmount(),
                        schedule.items());
    }
}
