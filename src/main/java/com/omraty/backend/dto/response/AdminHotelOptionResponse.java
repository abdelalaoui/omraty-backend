package com.omraty.backend.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/** GET/POST/PATCH /admin/hotel-options. prices : id de la carte de l'offre -> prix. */
public record AdminHotelOptionResponse(
        long id,
        long packageId,
        long medinaHotelId,
        long meccaHotelId,
        boolean enabled,
        int displayOrder,
        Map<Long, BigDecimal> prices,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
